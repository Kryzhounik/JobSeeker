"""Isolated tests for GUI geography sort snapshots."""

import json
import tempfile
import unittest
from pathlib import Path

from GUI import client_data


class SortGeographyTest(unittest.TestCase):
    def test_location_regions_and_updated_weights_are_loaded_from_fixture(self):
        with tempfile.TemporaryDirectory() as directory:
            resume = Path(directory) / "resume.ini"
            values = ["Paris, France", "Berlin, Germany", "Europe", "Remote worldwide"]
            resume.write_text(
                "[locations]\nFrance = 3\nEurope = 5\nGermany = 2\n"
                "[relocation]\nbase = 99\nFrance = 4\nGermany = 7\n",
                encoding="utf-8",
            )

            first = json.loads(client_data.load_sort_geography(str(resume), json.dumps(values)))
            self.assertEqual({"Paris, France": 3, "Berlin, Germany": 2,
                              "Europe": 5, "Remote worldwide": 5}, first["locations"])
            self.assertEqual({"Paris, France": 4, "Berlin, Germany": 7,
                              "Europe": 0, "Remote worldwide": 7}, first["relocation"])

            resume.write_text(
                "[locations]\nFrance = 9\nEurope = 1\nGermany = 2\n"
                "[relocation]\nbase = 99\nFrance = 8\nGermany = 3\n",
                encoding="utf-8",
            )
            changed = json.loads(client_data.load_sort_geography(str(resume), json.dumps(values)))
            self.assertEqual(9, changed["locations"]["Paris, France"])
            self.assertEqual(8, changed["relocation"]["Paris, France"])
            self.assertEqual(3, changed["relocation"]["Berlin, Germany"])


if __name__ == "__main__":
    unittest.main()
