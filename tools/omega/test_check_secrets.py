import contextlib
import io
import unittest

import check_secrets as c


# The samples are put together here, so this file holds none itself.
SAMPLES = {
    "private key": "-----BEGIN " + "RSA PRIVATE KEY-----",
    "AWS key": "AKIA" + "ABCDEFGHIJKLMNOP",
    "Google key": "AIza" + "a" * 35,
    "GitHub token": "ghp_" + "a1" * 18,
    "Slack token": "xoxb-" + "1234567890-abcdefghij",
    "AI provider key": "sk-ant-" + "x9" * 20,
    "Hugging Face token": "hf_" + "Ab" * 17,
    "web token": "eyJ" + "a" * 20 + ".eyJ" + "b" * 20 + "." + "c" * 20,
    "signing password": "storePassword" + ' = "correct-horse"',
}


class SecretsTest(unittest.TestCase):
    def test_every_kind_is_found_and_has_a_sample(self):
        self.assertEqual(set(c.KINDS), set(SAMPLES))
        for kind, text in SAMPLES.items():
            self.assertEqual([(2, kind)], c.in_text(f"first line\nval x = {text}\n"), kind)

    def test_usual_code_is_no_secret(self):
        for text in ("storePassword = System.getenv(\"FOT_STORE\")", 'keyPassword = "$fromEnvironment"', "sk-ant-...", "val hash = \"" + "ab12" * 16 + "\"", "AIza is how they begin"):
            self.assertEqual([], c.in_text(text), text)

    def test_one_line_more_than_the_known_samples_shows_all(self):
        (path, kind), n = next(iter(c.SAMPLES.items()))
        self.assertEqual([], c.unknown(path, [(1, kind)] * n))
        self.assertEqual(n + 1, len(c.unknown(path, [(1, kind)] * (n + 1))))
        self.assertEqual(1, len(c.unknown("other.kt", [(1, kind)])))

    def test_files_of_one_computer_are_found_by_name(self):
        for path in ("app/release.jks", "local.properties", "services/a/.env", ".env.local", "app/google-services.json"):
            self.assertTrue(c.in_name(path), path)
        for path in ("services/a/.env.example", "docs/keystore.md", "gradle.properties", "a/KeyStoreTest.kt"):
            self.assertFalse(c.in_name(path), path)

    def test_this_repository_is_clean(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            code = c.main()
        self.assertEqual(0, code, out.getvalue())


if __name__ == "__main__":
    unittest.main()
