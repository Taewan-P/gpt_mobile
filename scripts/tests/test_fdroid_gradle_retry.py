import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "ci" / "fdroid-gradle-retry.sh"
HILT = (
    "Plugin [id: 'com.google.dagger.hilt.android', version: '2.60.1', "
    "artifact: 'com.google.dagger:hilt-android-gradle-plugin:2.60.1', "
    "apply: false] was not found in any of the following sources:"
)
RATE_LIMIT = (
    "> Could not GET 'https://repo.maven.apache.org/maven2/example/artifact.pom'. "
    "Received status code 429 from server: Too Many Requests"
)


class FdroidGradleRetryTest(unittest.TestCase):
    def run_gradle(self, error="", failures=0, status=23):
        with tempfile.TemporaryDirectory() as temp:
            work = Path(temp)
            gradle = work / "fake gradle"
            gradle.write_text(
                '#!/bin/bash\n'
                'printf "%s\\n" "$@" >> "$CALLS"\n'
                'count=$(wc -l < "$ATTEMPTS" 2>/dev/null)\n'
                'echo run >> "$ATTEMPTS"\n'
                'if (( count < FAILURES )); then\n'
                '  printf "%s\\n" "$GRADLE_ERROR" >&2\n'
                '  exit "$GRADLE_STATUS"\n'
                'fi\n'
                'echo "BUILD SUCCESSFUL"\n'
            )
            sleep = work / "sleep"
            sleep.write_text('#!/bin/bash\nprintf "%s\\n" "$@" >> "$SLEEPS"\n')
            for executable in (gradle, sleep):
                executable.chmod(0o755)
            attempts = work / "attempts"
            attempts.touch()
            calls = work / "calls"
            sleeps = work / "sleeps"
            sleeps.touch()
            result = subprocess.run(
                ["bash", str(SCRIPT), str(gradle), "clean", "-Pexample=two words"],
                env={
                    **os.environ,
                    "PATH": f"{work}:{os.environ['PATH']}",
                    "ATTEMPTS": str(attempts),
                    "CALLS": str(calls),
                    "SLEEPS": str(sleeps),
                    "FAILURES": str(failures),
                    "GRADLE_ERROR": error,
                    "GRADLE_STATUS": str(status),
                    "TMPDIR": str(work),
                },
                capture_output=True,
                text=True,
                timeout=5,
            )
            self.assertEqual(
                sorted(p.name for p in work.iterdir()),
                ["attempts", "calls", "fake gradle", "sleep", "sleeps"],
                result.stderr,
            )
            count = len(attempts.read_text().splitlines())
            self.assertEqual(
                calls.read_text().splitlines(),
                ["--no-daemon", "--no-build-cache", "--console", "plain",
                 "clean", "-Pexample=two words"] * count,
            )
            return result, count, sleeps.read_text().splitlines()

    def test_success_does_not_retry(self):
        result, count, sleeps = self.run_gradle()
        self.assertEqual((result.returncode, count, sleeps), (0, 1, []))
        self.assertIn("BUILD SUCCESSFUL", result.stdout)

    def test_hilt_resolution_recovers_without_rebuilding_the_worktree(self):
        result, count, sleeps = self.run_gradle(HILT, failures=2)
        self.assertEqual((result.returncode, count, sleeps), (0, 3, ["15", "30"]))
        self.assertIn(HILT, result.stdout)
        self.assertIn("BUILD SUCCESSFUL", result.stdout)

    def test_maven_central_rate_limit_recovers(self):
        result, count, sleeps = self.run_gradle(RATE_LIMIT, failures=1)
        self.assertEqual((result.returncode, count, sleeps), (0, 2, ["15"]))

    def test_persistent_resolution_failure_is_not_hidden(self):
        result, count, sleeps = self.run_gradle(HILT, failures=3, status=47)
        self.assertEqual((result.returncode, count, sleeps), (47, 3, ["15", "30"]))

    def test_other_failures_are_not_retried(self):
        for error, status in (
            ("Kotlin compilation failed", 23),
            (RATE_LIMIT.replace("429", "404"), 23),
            (RATE_LIMIT.replace("repo.maven.apache.org", "example.org"), 23),
            (HILT.replace("com.google.dagger.hilt.android", "unknown.plugin"), 23),
            (HILT, 130),
        ):
            with self.subTest(error=error, status=status):
                result, count, sleeps = self.run_gradle(error, failures=1, status=status)
                self.assertEqual((result.returncode, count, sleeps), (status, 1, []))
