"""No network, live credentials or customer text."""
from pathlib import Path
import runpy
import unittest

probe = runpy.run_path(str(Path(__file__).resolve().parents[1] / "lab/approved_support_probe.py"))


class VisitorProofTest(unittest.TestCase):
    def setUp(self):
        self.sources = {"guest-guide": {"reference": "approved/domains.txt"},
                        "internal-guide": {"reference": "restricted/operator.txt"}}
        self.reply = dict(success=True, answer="Use TXT and CNAME", sources=[{"id": "guest-guide"}])

    def check(self, **changes):
        probe["verify_visitor_answer"](dict(self.reply, **changes), self.sources, {"guest-guide"}, "guest-guide")

    def test_approved_evidence(self):
        self.check()
        self.check(sources=[], ragResponse={"source": "approved/domains.txt"})

    def test_private_identity_anywhere_in_response(self):
        for change in [{"sources": self.reply["sources"] + [{"id": "internal-guide"}]},
                       {"answer": "TXT and CNAME. See operator.txt"},
                       {"diagnostics": {"key": "restricted/operator.txt"}}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                self.check(**change)

    def test_no_unverified_answers_or_actions(self):
        for change in [{"sources": [], "answer": "guest-guide says TXT and CNAME"},
                       {"actions": [{"id": "unrequested"}]}, {"success": False}, {"answer": "No evidence"}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                self.check(**change)

    def test_reject_incorrect_approval(self):
        owner = dict(customerId="c", tenantId="t", deploymentId="d", releaseId="r", targetProfileId="w")
        review = dict(owner=owner, prefix=probe["digest"]("approved/"), binding="b", bucket="test")
        rows = [dict(reference=f"{i}.txt", publicApproved=i < 12, processing={"size": 123},
                     size=123, versionId=f"version-{i}", etag="tag", sha256="0"*64) for i in range(14)]
        manifest = dict(owner=owner, bucket="test", bindingRef="b", schemaVersion=1, region="eu-north-1", prefix="approved/",
                        datasetId="support-documents", documents=rows)
        self.assertEqual(probe["validate"](manifest, review), rows)
        for change in [{"owner": dict(owner, tenantId="other")}, {"bindingRef": "other"},
                       {"documents": rows[:13]}, {"prefix": "other/"}]:
            with self.subTest(change=change.keys()), self.assertRaises(RuntimeError):
                probe["validate"](dict(manifest, **change), review)
        for change in [{"reference": "../other.txt"}, {"versionId": "null"}, {"reference": "2.txt"},
                       {"publicApproved": False}]:
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                probe["validate"](dict(manifest, documents=[dict(rows[0], **change), *rows[1:]]), review)
