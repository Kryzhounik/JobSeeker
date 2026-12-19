from __future__ import annotations

import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


DRIVER_ROOT = Path(__file__).resolve().parents[1]
PATHS_MODULE = DRIVER_ROOT / "common" / "paths.py"
INSPECT_PATHS = (
    "import json; from common import paths; "
    "print(json.dumps({name: str(getattr(paths, name)) for name in "
    "('CODE_ROOT', 'PROJECT_ROOT', 'DATA_ROOT', 'PROFILE_ROOT')}))"
)


class RuntimePathsTest(unittest.TestCase):
    def test_defaults_project_and_data_paths_to_runtime(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            runtime = root / "runtime"
            home = root / "home"
            self._copy_paths_module(runtime)

            actual = self._read_paths(runtime, home)

            self.assertEqual(
                actual,
                {
                    "CODE_ROOT": str(runtime),
                    "PROJECT_ROOT": str(runtime),
                    "DATA_ROOT": str(runtime / "Data"),
                    "PROFILE_ROOT": str(runtime / "Data" / "Profile"),
                },
            )

    def test_seek_home_changes_writable_paths_not_code_root(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            runtime = root / "runtime"
            home = root / "home"
            self._copy_paths_module(runtime)

            actual = self._read_paths(runtime, home, seeker_home=home)

            self.assertEqual(
                actual,
                {
                    "CODE_ROOT": str(runtime),
                    "PROJECT_ROOT": str(home),
                    "DATA_ROOT": str(home / "Data"),
                    "PROFILE_ROOT": str(home / "Data" / "Profile"),
                },
            )

    @staticmethod
    def _copy_paths_module(runtime: Path) -> None:
        module = runtime / "Driver" / "common" / "paths.py"
        module.parent.mkdir(parents=True)
        shutil.copy2(PATHS_MODULE, module)

    def _read_paths(
        self, runtime: Path, home: Path, seeker_home: Path | None = None
    ) -> dict[str, str]:
        env = os.environ.copy()
        home.mkdir(parents=True)
        env.pop("SEEKER_HOME", None)
        env["PYTHONPATH"] = str(runtime / "Driver")
        if seeker_home is not None:
            env["SEEKER_HOME"] = str(seeker_home)
        result = subprocess.run(
            [sys.executable, "-c", INSPECT_PATHS],
            cwd=home,
            env=env,
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(
            result.returncode,
            0,
            f"Path inspection subprocess failed ({result.returncode}):\n"
            f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}",
        )
        return json.loads(result.stdout)


if __name__ == "__main__":
    unittest.main()
