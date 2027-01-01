"""Run the SDK's resource, file, locale and formatting helpers with offline stubs."""

import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, mock_open, patch


class SvgDrawable:
    def __init__(self, xml):
        self.xml = xml
        self.bounds = None

    def setBounds(self, left, top, right, bottom):
        self.bounds = (left, top, right, bottom)

    def setAspectFill(self, fill):
        self.fill = fill

    def setupGradient(self, key, alpha, background):
        self.gradient = (key, alpha, background)


class LocaleController:
    language = "fr"

    @classmethod
    def getInstance(cls):
        return SimpleNamespace(getCurrentLocaleInfo=lambda: SimpleNamespace(getLangCode=lambda: cls.language))

    @staticmethod
    def getString(key):
        return "Annuler" if key == "Cancel" else "LOC_ERR:" + key


def lottie(file, json, width, height, options, limit_fps, colors, fitz, single_channel):
    return file, json, width, height, options, limit_fps, colors, fitz, single_channel


classes = {
    "android.graphics.Bitmap": SimpleNamespace(createScaledBitmap=lambda src, w, h, smooth: (src, w, h, smooth)),
    "android.graphics.drawable.Drawable": SimpleNamespace(
        createFromPath=lambda path: SimpleNamespace(getBitmap=lambda: "bitmap")),
    "android.graphics.drawable.BitmapDrawable": lambda resources, bitmap: (resources, bitmap),
    "java.io.File": lambda path: ("file", path),
    "org.telegram.messenger.AndroidUtilities": SimpleNamespace(dp=lambda value: value * 3),
    "org.telegram.messenger.ApplicationLoader": object,
    "org.telegram.messenger.ImageLocation": object,
    "org.telegram.messenger.LocaleController": LocaleController,
    "org.telegram.messenger.SvgHelper": SimpleNamespace(
        getDrawable=SvgDrawable, getBitmap=lambda xml, w, h, white: (xml, w, h, white)),
    "org.telegram.ui.Components.RLottieDrawable": lottie,
    "org.telegram.tgnet.TLRPC": SimpleNamespace(TL_messageEntityBold=SimpleNamespace),
    "com.exteragram.messenger.plugins.PluginsController": object,
}
sys.modules["java"] = SimpleNamespace(jclass=classes.__getitem__)
sys.modules["yaml"] = SimpleNamespace()
sys.modules["android_utils"] = SimpleNamespace(log=lambda msg: None)
sys.modules["client_utils"] = SimpleNamespace(get_context=lambda: SimpleNamespace(getResources=lambda: "ui"))

# Import the helpers directly, without running the plugin packages' initializers.
sdk = Path(__file__).resolve().parents[1] / "sdk_pysrc"
sys.path[:0] = [str(sdk), str(sdk / "elyxcore"), str(sdk / "extera_utils")]
import assets
import file_utils
from localization import Strings, pluralization_string
from text_formatting import parse_text


class ResourcesTest(unittest.TestCase):
    def setUp(self):
        self.asset = assets.Asset.from_path("fixture/icon.svg")
        self.asset.content_string = lambda: '<svg width="80" height="40"/>'

    def test_bitmap_uses_ui_resources(self):
        self.assertEqual(self.asset.to_bitmap_drawable(18, 12), ("ui", ("bitmap", 18, 12, True)))

    def test_svg_preserves_xml_and_requested_bounds(self):
        original = self.asset.to_svg_drawable()
        self.assertEqual(original.xml, self.asset.content_string())
        self.assertIsNone(original.bounds)
        resized = self.asset.to_svg_drawable(22, 13)
        self.assertEqual(resized.bounds, (0, 0, 22, 13))
        self.assertFalse(resized.fill)
        self.assertEqual(self.asset.to_svg_bitmap(22, 13, True), (original.xml, 22, 13, True))
        self.assertEqual(self.asset.to_svg_bitmap(), (original.xml, 32, 32, False))
        self.assertEqual(self.asset.to_svg_thumb(4, 0.6).gradient, (4, 0.6, False))

    def test_bad_svg_does_not_configure_a_null_drawable(self):
        with patch.object(assets.SvgHelper, "getDrawable", return_value=None):
            self.assertIsNone(self.asset.to_svg_drawable(16, 12))
            self.assertIsNone(self.asset.to_svg_thumb(1, 0.5))

    def test_lottie_passes_json_not_the_source_file(self):
        self.asset.content_string = lambda: '{"fr":30}'
        self.assertEqual(self.asset.to_lottie_drawable(15, 11),
                         (("file", ""), '{"fr":30}', 45, 33, None, False, None, 0, False))
        self.asset.content_string = lambda: "  "
        self.assertIsNone(self.asset.to_lottie_drawable())


class FileHelpersTest(unittest.TestCase):
    def setUp(self):
        self.io = mock_open(read_data="text")
        self.fs = Mock()
        self.fs.path.dirname.return_value = "folder"
        self.fs.path.exists.return_value = True
        self.enterContext(patch.object(file_utils, "open", self.io, create=True))
        self.enterContext(patch.object(file_utils, "os", self.fs))

    def test_path_spellings(self):
        path = "folder/item"
        for key, dir_key in (("path", "path"), ("file_path", "dir_path")):
            with self.subTest(key=key):
                kwargs = {key: path}
                self.assertEqual(file_utils.ensure_dir_exists(**{dir_key: "folder"}), "folder")
                self.fs.makedirs.assert_called_with("folder", exist_ok=True)
                self.assertEqual(file_utils.write_file(content="abc", **kwargs), path)
                self.io.assert_called_with(path, "w", encoding="utf-8")
                self.io().write.assert_called_with("abc")
                self.assertEqual(file_utils.write_file_bytes(content=b"abc", **kwargs), path)
                self.io.assert_called_with(path, "wb")
                self.io().write.assert_called_with(b"abc")
                self.io().read.return_value = "text"
                self.assertEqual(file_utils.read_file(**kwargs), "text")
                self.io.assert_called_with(path, "r", encoding="utf-8")
                self.io().read.return_value = b"text"
                self.assertEqual(file_utils.read_file_bytes(**kwargs), b"text")
                self.io.assert_called_with(path, "rb")
                self.assertTrue(file_utils.delete_file(**kwargs))
                self.fs.remove.assert_called_with(path)

    def test_positional_arguments_and_error_default(self):
        self.assertEqual(file_utils.write_file("item", "data"), "item")
        self.io.side_effect = OSError
        self.assertEqual(file_utils.read_file("item", True, b"missing"), b"missing")
        self.assertEqual(file_utils.read_file(file_path="item", default="fallback"), "fallback")

    def test_missing_or_ambiguous_arguments_do_not_touch_files(self):
        for func in (file_utils.read_file, file_utils.read_file_bytes, file_utils.write_file,
                     file_utils.write_file_bytes, file_utils.delete_file, file_utils.ensure_dir_exists):
            with self.subTest(function=func.__name__):
                alias = "dir_path" if func is file_utils.ensure_dir_exists else "file_path"
                kwargs = {"content": "x"} if func in (file_utils.write_file, file_utils.write_file_bytes) else {}
                with self.assertRaises(TypeError):
                    func(**kwargs)
                with self.assertRaises(TypeError):
                    func("a", **{alias: "b"}, **kwargs)
        with self.assertRaises(TypeError):
            file_utils.write_file_bytes(file_path="a")
        self.io.assert_not_called()
        self.assertFalse(self.fs.mock_calls)


class StringsTest(unittest.TestCase):
    def setUp(self):
        self.catalog = Strings({"fr": {"hi": "Salut", "empty": ""},
                                "en": {"hi": "Hello", "name": "Hi {who}", "empty": "not blank"}})

    def test_per_key_fallback_and_explicit_locale(self):
        self.assertEqual(self.catalog.hi, "Salut")
        self.assertEqual(self.catalog["empty"], "")
        self.assertEqual(self.catalog.get("name"), "Hi {who}")
        self.assertEqual(self.catalog("name", who="A"), "Hi A")
        self.assertEqual(self.catalog.get_with_locale("hi", locale="de"), "Hello")
        self.assertEqual(Strings({"key": "flat"})("key"), "flat")

    def test_missing_host_string_and_default_format(self):
        self.assertEqual(self.catalog("missing", "Default: {n}", n=2), "Default: 2")
        self.assertEqual(self.catalog.get("missing", ""), "")
        self.assertEqual(self.catalog("missing"), "missing")
        self.assertEqual(self.catalog("Cancel"), "Annuler")

    def test_language_and_plural_forms(self):
        self.assertEqual(Strings.get_current_language(), "fr")
        self.assertEqual(self.catalog.get_current_language(), "fr")
        forms = ["one", "few", "many"]
        for select in (pluralization_string, Strings.pluralization_string, self.catalog.pluralization_string):
            self.assertEqual([select(n, forms) for n in (21, 22, 12)], forms)
        self.assertEqual(Strings({"en": {"items": forms}}).pluralize(12, "items"), "12 many")


class FormattingTest(unittest.TestCase):
    def test_disable_parsing(self):
        raw = "<b>x</b> **x**"
        for mode in (None, ""):
            self.assertEqual(parse_text(raw, mode), {"message": raw, "entities": []})
            self.assertEqual(parse_text(raw, mode, True), {"caption": raw, "entities": []})

    def test_default_html_and_markdown(self):
        for parsed in (parse_text("<b>x</b>"), parse_text("**x**", "Markdown")):
            self.assertEqual(parsed["message"], "x")
            entity, = parsed["entities"]
            self.assertEqual((entity.offset, entity.length), (0, 1))
        with self.assertRaises(ValueError):
            parse_text("x", "unsupported")


if __name__ == "__main__":
    unittest.main()
