"""Source rules for the app that only show on a phone or in a code review otherwise."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "android/app/src/main/java/io/github/reyvanza/pocketslicer"


class AppSourceRules(unittest.TestCase):
    def test_the_api_key_is_not_in_saved_state(self):
        # rememberSaveable writes into the saved-state Bundle, which can leave the process.
        source = (APP / "ui/PrinterScreen.kt").read_text()
        for name in ("address", "apiKey", "camUrl"):
            self.assertNotRegex(source, rf"{name}\s+by\s+rememberSaveable")
            self.assertRegex(source, rf"var {name} by remember \{{")

    def test_incoming_intents_are_limited_to_content_addresses(self):
        source = (APP / "ui/MainActivity.kt").read_text()
        self.assertRegex(source, r"UriPolicy\.isOpenableScheme\(uri\.scheme\)")
        self.assertLess(source.index("UriPolicy.isOpenableScheme"), source.rindex("viewModel.open(uri)"))


if __name__ == "__main__":
    unittest.main()
