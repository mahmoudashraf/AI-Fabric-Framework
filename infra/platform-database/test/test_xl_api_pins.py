from pathlib import Path
import runpy
import unittest


ops = runpy.run_path(str(Path(__file__).parents[1] / "tools/xl_api_pins.py"))
old = "sha256:" + "a" * 64
new = "sha256:" + "b" * 64
repo = ops["REPOSITORY"]
live = {"Image": old, "Config": {"Image": repo + old}}
candidate = {"Id": new, "RepoDigests": [repo + new], "Architecture": "amd64", "Os": "linux"}
compose = ("    image: " + repo + old + "\n").encode()
env = ("IMAGE_ID=" + old + "\nOTHER=" + old + "\n").encode()


class ApiPinTest(unittest.TestCase):
    def test_prevents_api_only_change(self):
        with self.assertRaises(ValueError):
            ops["check_pair"](repo + new, env, new)

    def test_does_not_replace_unrelated_values(self):
        output, links = ops["plan_pair"](compose, env, live, candidate)
        self.assertEqual(compose.replace(old.encode(), new.encode()), output)
        self.assertEqual(env.replace(old.encode(), new.encode(), 1), links)
        ops["check_pair"](repo + new, links, new)

    def test_ambiguous_or_wrong_inputs_cannot_restart(self):
        for text, links, image in ((compose, b"", candidate), (compose, env + env, candidate),
                                   (compose, env + b"  IMAGE_ID=other\n", candidate),
                                   (compose * 2, env, candidate), (compose, env, dict(candidate, RepoDigests=[])),
                                   (compose, env, dict(candidate, Architecture="arm64"))):
            with self.assertRaises(ValueError):
                ops["plan_pair"](text, links, live, image)
