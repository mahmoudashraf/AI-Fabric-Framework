"""Exercise the same prepare and post-stop SQL against disposable local PostgreSQL."""
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile
import unittest


host = runpy.run_path(str(Path(__file__).with_name("fleet-force-host.py")))
scope = dict(brain="demo", target="staging", release="rel-12345678")
idle = dict(scope, idle_without_worker=True)


@unittest.skipUnless(all(shutil.which(t) for t in ("pg_ctl", "initdb", "psql")), "PostgreSQL tools required")
class ForceHostTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = tempfile.TemporaryDirectory(prefix="fleet-", dir="/tmp")
        cls.addClassCleanup(directory.cleanup)
        cls.socket = directory.name
        data = cls.socket + "/data"
        subprocess.run(["initdb", "-D", data, "-U", "fleet", "-A", "trust", "--no-locale"],
                       check=True, stdout=subprocess.DEVNULL)
        ctl = ["pg_ctl", "-s", "-w", "-D", data]
        subprocess.run(ctl + ["start", "-l", cls.socket + "/log", "-o", f"-h '' -k {cls.socket}"], check=True)
        cls.addClassCleanup(subprocess.run, ctl + ["stop", "-m", "fast"], check=True)

    def sql(self, statement, reject=False):
        result = subprocess.run(["psql", "-XqAt", "-h", self.socket, "-d", "postgres", "-U", "fleet",
                                 "-v", "ON_ERROR_STOP=1"], input=statement, text=True, capture_output=True)
        if reject:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("writer or scope changed", result.stderr)
        else:
            self.assertEqual(result.returncode, 0, result.stderr)
        return result.stdout.strip()

    def setUp(self):
        self.sql("""
            DROP TABLE IF EXISTS provider_budget_approval, loomai_worker_release, loomai_worker_run,
                ai_specialist_execution, ai_specialist_chain_execution, loomai_fleet_abandonment;
            CREATE TABLE provider_budget_approval (deployment_id text, target_profile_id text);
            CREATE TABLE loomai_worker_release (release_id text, draining boolean);
            CREATE TABLE loomai_worker_run (ref text, due bigint, purge_after bigint, payload text);
            CREATE TABLE ai_specialist_execution (invocation_id text, completed_at timestamp, status text,
                failure_reason text, updated_at timestamp, lease_owner text, lease_until timestamp,
                goal_notification_pending boolean, next_eligible_at timestamp, version int);
            CREATE TABLE ai_specialist_chain_execution (LIKE ai_specialist_execution, execution_id text);
            INSERT INTO provider_budget_approval VALUES ('demo','staging');
        """)

    def test_empty_worker_requires_explicit_mode_and_leaves_no_registration(self):
        self.assertEqual(self.sql("SELECT " + host["release_check"](scope)), "f")
        self.sql(host["abandon"](scope, "a" * 64), reject=True)
        self.assertEqual(self.sql("SELECT " + host["release_check"](idle)), "t")
        self.sql(host["abandon"](idle, "a" * 64))
        self.assertEqual(self.sql("SELECT pending_count, execution_count FROM loomai_fleet_abandonment"), "0|0")
        self.assertEqual(self.sql("SELECT count(*) FROM loomai_worker_release"), "0")

    def test_drift_after_prepare_blocks_abandonment(self):
        for change in (
            "DELETE FROM provider_budget_approval",
            "INSERT INTO provider_budget_approval VALUES ('other','staging')",
            "UPDATE provider_budget_approval SET target_profile_id='other'",
            "INSERT INTO loomai_worker_release VALUES ('rel-12345678',false)",
            "INSERT INTO loomai_worker_run VALUES ('w',0,0,'')",
            "INSERT INTO ai_specialist_execution (status) VALUES ('ACTIVE')",
            "INSERT INTO ai_specialist_execution (completed_at,goal_notification_pending) VALUES (now(),true)",
            "INSERT INTO ai_specialist_chain_execution (status) VALUES ('ACTIVE')",
        ):
            with self.subTest(change=change):
                # The rejected statement rolls back both the change and the attempted stop.
                self.assertEqual(self.sql("SELECT " + host["release_check"](idle)), "t")
                self.sql(host["abandon"](idle, "a" * 64).replace("BEGIN;", "BEGIN; " + change + ";"), reject=True)

    def test_registered_release_still_requires_exact_match(self):
        self.sql("INSERT INTO loomai_worker_release VALUES ('rel-12345678',false)")
        self.sql(host["abandon"](dict(scope, release="rel-00000000"), "b" * 64), reject=True)
        self.sql(host["abandon"](scope, "b" * 64))
        self.assertEqual(self.sql("SELECT draining FROM loomai_worker_release"), "t")


if __name__ == "__main__":
    unittest.main()
