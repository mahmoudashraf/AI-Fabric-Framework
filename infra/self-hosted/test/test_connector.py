import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("connector", Path(__file__).parents[1] / "connector.py")
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)


class InstallationTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.bundle = Path(temp.name)
        self.output = self.bundle / "split"
        self.endpoint = "https://customer.internal:9443"
        meta = dict(splitHostContract=tool.CONTRACT, targetId="target", tenantId="tenant",
                    image="test.example/app@sha256:"+"a"*64, deploymentId="brain", customerId="customer",
                    releaseId="release", authorityFingerprint="binding")
        plan = {"contract": tool.CONTRACT}
        for role in tool.ROLES:
            env = dict(PLATFORM_COOLIFY_SERVICE_ROLE=role, AUTHZ_BASE_URL="$"+"{PAIRED_CONNECTOR_ORIGIN:?required}",
                       REST_CONNECTOR_RUNTIME_PROXY_BASE_URL="http://runtime:8097")
            service = dict(image=meta["image"],environment=env)
            plan[role] = dict(compose={"services":{role:service,"postgres":{"image":"postgres"}}})
        plan["connector"].update(credentials=["APP_ADMIN_API_KEY","CONNECTOR_API_KEY"],
                                 inputs=["PAIRED_RUNTIME_ORIGIN","CUSTOMER_API_TOKEN"])
        plan["runtime"].update(credentials=["AI_ACTIONS_CONNECTOR_ADMIN_API_KEY","ACTIONS_CONNECTOR_API_KEY",
                                            "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY"],
                               inputs=["OPENAI_API_KEY","PAIRED_CONNECTOR_ORIGIN"])
        files = {"identity.json":dict(meta,runtimeBaseUrl="https://brain.customer.example"),
                 "postgres-init/10-connector.sql":"init","PRIVATE_API.md":"docs","tools/check-identity.mjs":"check",
                 "split-host.json":plan, **{"config/"+name:"{}" for name in tool.CONFIG}}
        files["config/deployment-manifest.json"] = {"securityConfig":{"authzBaseUrl":"http://connector:8082"}}
        for file in files:
            (self.bundle / file).parent.mkdir(exist_ok=True)
        meta["filesSha256"] = {name:tool.write(self.bundle/name, data) for name,data in files.items()}
        tool.write(self.bundle/"bundle.json",meta)
        lines = ["# Binding: binding","APP_ADMIN_API_KEY='"+"x"*30+"'","CONNECTOR_API_KEY='"+"y"*30+"'",
                 "AI_ACTIONS_CONNECTOR_ADMIN_API_KEY='"+"x"*30+"'","ACTIONS_CONNECTOR_API_KEY='"+"y"*30+"'",
                 "AI_FABRIC_RUNTIME_PRIVATE_ASSERTION_SIGNING_KEY='"+"z"*30+"'"]
        tool.write(self.bundle/"runtime-credentials.env","\n".join(lines))

    def prepare(self):
        tool.prepare(self.bundle,self.endpoint,self.output)

    def test_remote_receives_only_its_role(self):
        self.prepare()
        remote = self.output/"connector"
        local = self.output/"runtime"
        self.assertEqual({f.name for f in (remote/"config").iterdir()}, {"actions-routing.yml"})
        self.assertEqual((remote/"local.env").read_text(),"CUSTOMER_API_TOKEN=\n")
        self.assertNotIn("z"*30,(remote/"authority.env").read_text())
        self.assertIn("https://brain.customer.example",(remote/"compose.yaml").read_text())
        self.assertIn(self.endpoint,(local/"config/deployment-manifest.json").read_text())
        self.assertNotEqual(tool.release(local,"runtime")["project"],tool.release(remote,"connector")["project"])
        with self.assertRaises(ValueError):
            tool.release(remote,"runtime")
        (remote/"compose.yaml").write_text("{}")
        with self.assertRaises(ValueError):
            tool.release(remote,"connector")

    def test_origin_rejections(self):
        for bad in ("http://host.local","https://admin@host.local","https://host.local:0",
                    "https://host.local/?key=1","https://host.local/foo","https://host.local#fragment"):
            with self.assertRaises(ValueError):
                tool.origin(bad)

    def test_wrong_authority_and_modified_route(self):
        credentials = self.bundle/"runtime-credentials.env"
        original = credentials.read_text()
        credentials.write_text(original.replace("binding","other"))
        with self.assertRaisesRegex(ValueError,"exact binding"):
            self.prepare()
        credentials.write_text(original)
        (self.bundle/"config/actions-routing.yml").write_text("modified")
        with self.assertRaisesRegex(ValueError,"Bundle file changed"):
            self.prepare()

    def test_wrong_key_must_be_denied_before_real_admin_check(self):
        self.prepare()
        root = self.output/"runtime"
        info = tool.release(root,"runtime")
        with patch.object(tool,"compose",return_value=b"{}\n200") as call:
            with self.assertRaisesRegex(ValueError,"deny"):
                tool.check_link(root,self.bundle,info)
            self.assertEqual(call.call_count,1)
        body = {"success":True,"connector":{"inboundAuth":{"allowUnauthenticated":False,
                "apiKey":{"enabled":True,"valueConfigured":True}}}}
        with patch.object(tool,"compose",side_effect=[b"{}\n401", json.dumps(body).encode()+b"\n200"]):
            tool.check_link(root,self.bundle,info)

    def test_failed_upgrade_keeps_original_release_and_database(self):
        self.prepare()
        root = self.output/"connector"
        state = self.bundle/"state"
        state.mkdir(mode=0o700)
        info = tool.release(root,"connector")
        tool.write(state/"database.env","existing")
        previous = tool.write(state/"active.json",dict(current=str(root),identity=tool.identity(info)))
        self.output = self.bundle/"other"
        self.prepare()
        with patch.object(tool,"compose",side_effect=[b"",ValueError("failed upgrade")]):
            with self.assertRaisesRegex(ValueError,"failed upgrade"):
                tool.manage("connector","upgrade",state,self.output/"connector")
        self.assertEqual((state/"database.env").read_text(),"existing")
        self.assertEqual(hashlib.sha256((state/"active.json").read_bytes()).hexdigest(),previous)
