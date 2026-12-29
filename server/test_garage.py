"""Network-free endpoint tests. Run python -m unittest discover -s server -v."""
import base64
import io
import json
import unittest
from unittest.mock import patch

import httpx
from PIL import Image

import garage


def jpeg():
    buf = io.BytesIO()
    exif = Image.Exif()
    exif[270] = "private note"
    Image.new("RGB", (192, 120), "navy").save(buf, "JPEG", exif=exif)
    return base64.b64encode(buf.getvalue()).decode()


def message(text, urls=()):
    annotations = []
    for i, url in enumerate(urls, 1):
        annotation = {"type": "url_citation", "url": url}
        marker = f"[{i}]"
        if marker in text:
            start = text.index(marker)
            annotation.update(start_index=start, end_index=start + len(marker))
        annotations.append(annotation)
    return {"status": "completed", "output": [
        {"type": "message", "content": [{"type": "output_text", "text": text,
                                          "annotations": annotations}]}
    ]}


def group_data():
    data = {}
    for name, (_, keys) in garage.GROUPS.items():
        data[name] = dict.fromkeys(keys, "")
        data[name]["ref"] = 1
    data["toy"].update(make="Datsun", model="240Z", number="62/250", position="4/10",
                       year="1970", release="2025", sku="JBB66")
    data["specs"].update(ref=2, drive="FR", power="152", speed="196", acceleration="8.7")
    data["set"]["members"] = ["Datsun 240Z", "Datsun 240Z", "Другой автомобиль"]
    data["story"].update(fact="Объем двигателя 2,4 л.", task="Найди зеркала.")
    return data


class GarageTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.calls = []
        self.data = group_data()
        self.urls = ["https://example.com/toy", "https://example.org/car"]
        self.report = "toy [1], car [2]"
        self.status = 200
        self.settings = garage.Settings("T" * 36, "K" * 40)

        def upstream(request):
            self.assertEqual(str(request.url), garage.API)
            self.assertEqual(request.headers["Authorization"], "Bearer " + self.settings.key)
            self.calls.append(json.loads(request.content))
            if self.status != 200:
                return httpx.Response(self.status, text="restricted error description")
            result = (message(self.report, self.urls) if "tools" in self.calls[-1]
                      else message(json.dumps(self.data)))
            return httpx.Response(200, json=result)

        app = garage.create_app(self.settings, httpx.MockTransport(upstream))
        await self.enterAsyncContext(app.router.lifespan_context(app))
        self.client = await self.enterAsyncContext(httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="https://garage.example.org",
        ))
        self.headers = {"Authorization": "Bearer " + self.settings.token}

    async def post(self, payload):
        return await self.client.post("/v1/enrich", headers=self.headers, json=payload)

    async def test_config(self):
        for token in ("", "T" * 15, "K" * 40, "я" * 40):
            with self.assertRaises(RuntimeError):
                garage.Settings(token, self.settings.key)
        with self.assertRaises(RuntimeError):
            garage.Settings(self.settings.token, "")
        self.assertNotIn(self.settings.key, repr(self.settings))

    async def test_auth_and_health(self):
        res = await self.client.get("/healthz")
        self.assertEqual(res.json(), {"ok": True})
        res = await self.client.post("/v1/enrich", content="bad")
        self.assertEqual(res.status_code, 401)
        res = await self.client.post("/v1/enrich", headers=self.headers, content="{}")
        self.assertEqual(res.status_code, 415)
        self.assertEqual(self.calls, [])

    async def test_partial_card_without_photos(self):
        req = {"car": {"id": "private", "model": "240Z", "no": 5, "back": "secret", "url": "private"}}
        res = await self.post(req)
        self.assertEqual(res.status_code, 200)
        result = res.json()["car"]
        self.assertEqual(result["make"], "Datsun")
        self.assertEqual(result["sku"], "JBB66")
        self.assertEqual(result["acceleration"], "8,7")
        self.assertEqual(result["members"], ["Datsun 240Z", "Другой автомобиль"])
        self.assertEqual([s["url"] for s in result["sources"]], self.urls)
        self.assertEqual(len(self.calls), 2)
        research, formatter = self.calls
        self.assertEqual(research["tools"], [{"type": "web_search"}])
        self.assertEqual(research["tool_choice"], "required")
        self.assertNotIn("tools", formatter)
        self.assertTrue(formatter["text"]["format"]["strict"])
        self.assertEqual(json.loads(research["input"][0]["content"][0]["text"]), {"model": "240Z"})
        for call in self.calls:
            self.assertFalse(call["store"])
            self.assertNotIn(self.settings.token, str(call))

    async def test_front_without_exif(self):
        res = await self.post({"images": [jpeg()]})
        self.assertEqual(res.status_code, 200)
        content = self.calls[0]["input"][0]["content"]
        self.assertEqual(len(content), 2)
        for item in content[1:]:
            self.assertEqual(item["type"], "input_image")
            raw = base64.b64decode(item["image_url"].split(",")[1])
            self.assertNotIn(b"private note", raw)
        self.assertNotIn("image_url", self.calls[1]["input"])

    async def test_bad_payloads(self):
        for req in (None, {}, {"car": {"model": 1}}, {"images": ["!"]},
                    {"images": ["YWJj"]}, {"images": [jpeg()] * 2},
                    {"car": {"sku": "https://example.com/"}}, {"car": {"model": "x" * 161}}):
            res = await self.post(req if req is not None else [])
            self.assertEqual(res.status_code, 422)
        self.assertEqual(self.calls, [])

    def edition_report(self, marker="Метка TH на двери", note="На двери видна метка TH."):
        # Fictional examples exercise the source binding, not real Mattel data.
        self.report = ("toy [1], car [2]\nВЫПУСК | Datsun 240Z | 2025 | JBB66 | "
                       f"Super Treasure Hunt | {marker} | {note} [3]")
        self.urls[2:] = ["https://creations.mattel.com/products/test-item"]

    async def test_front_and_inline_edition_citation(self):
        self.edition_report()
        self.data["toy"].update(evidence="https://injected.org/", rarity=5, interest=5)
        res = await self.post({"images": [jpeg()], "car": {"year": "’70", "model": "240Z"}})
        car = res.json()["car"]
        self.assertEqual(car["edition"], "Super Treasure Hunt")
        self.assertEqual(car["collectible"], "На двери видна метка TH.")
        self.assertEqual(car["evidence"], self.urls[2])
        self.assertEqual(car["sources"][-1], {"title": "Выпуск", "url": self.urls[2]})
        self.assertNotIn("rarity", car)
        self.assertNotIn("interest", car)

    async def test_sku_without_photo_not_pack(self):
        self.edition_report(marker="-")
        self.urls[2] = "https://www.hwtreasure.com/2025/test-car/"
        res = await self.post({"car": {"sku": "JBB66"}})
        self.assertEqual(res.json()["car"]["evidence"], self.urls[2])
        for hints in ({"sku": "JBB66", "kind": "5-Pack"}, {"sku": "JBB67"},
                      {"model": "240Z"}, {"model": "300ZX", "sku": "JBB66"},
                      {"release": "2022", "sku": "JBB66"}):
            res = await self.post({"car": hints})
            self.assertNotIn("edition", res.json()["car"])

    async def test_edition_needs_its_own_trusted_link(self):
        self.edition_report()
        for bad in ("https://creations.mattel.com.example.org/test", "https://example.org/market",
                    "https://www.hwtreasure.com/treasure-hunt-checklist/", "https://mattel.com/",
                    "https://creations.mattel.com/blogs/inside-look/how-to-spot-a-treasure-hunt-car"):
            self.urls[2] = bad
            car = (await self.post({"images": [jpeg()]})).json()["car"]
            self.assertEqual(car["model"], "240Z")
            self.assertFalse({"edition", "collectible", "evidence"}.intersection(car))
        self.edition_report()
        self.report = self.report.replace(" [3]", "\nДругой факт [3]")
        res = await self.post({"images": [jpeg()]})
        self.assertNotIn("edition", res.json()["car"])

    async def test_no_marker_no_price_no_rating(self):
        self.data["story"].update(fact="Это точно Treasure Hunt")
        self.data["toy"].update(kind="STH")
        for marker in ("-", "метка TH не видна", "блестящая краска"):
            self.edition_report(marker=marker)
            res = await self.post({"images": [jpeg()]})
            self.assertFalse({"edition", "collectible", "fact", "kind"}.intersection(res.json()["car"]))
        for note in ("Цена 200 рублей", "Рейтинг 5/5", "В продаже за 2000", "Пример 100 USD", "Чудо ★★★"):
            self.edition_report(note=note)
            res = await self.post({"images": [jpeg()]})
            self.assertNotIn("edition", res.json()["car"])

    async def test_size_limits(self):
        with patch.object(garage, "MAX_BODY", 32):
            res = await self.post({"images": [jpeg()]})
            self.assertEqual(res.status_code, 413)
        with patch.object(garage, "MAX_IMAGE", 32):
            res = await self.post({"images": [jpeg()]})
            self.assertEqual(res.status_code, 422)
        self.assertEqual(self.calls, [])

    async def test_rejects_bad_urls_and_no_citations(self):
        self.urls = ["http://example.org", "https://evil.local", "file:///etc/hosts",
                     "https://127.0.0.1", "https://a@b.com", "https://localhost/",
                     "javascript:void(0)", "https://example.com/\n", "https://a.com:999/"]
        res = await self.post({"car": {"sku": "JLN11"}})
        self.assertEqual(res.json()["car"], {})
        self.assertTrue(res.json()["warnings"])
        self.assertEqual(len(self.calls), 1)

    async def test_unavailable_ref_and_unknown_properties(self):
        self.data["specs"].update(ref=42)
        self.data["toy"].update(id="ignore", number="999/250", price="no", color="555 ₽")
        self.data["story"].update(task="https://unrelated.com", bonus="Цена 450")
        res = await self.post({"car": {"model": "240Z"}})
        car = res.json()["car"]
        for key in ["power", "id", "price", "number", "task", "bonus", "color"]:
            self.assertNotIn(key, car)
        self.assertEqual(car["model"], "240Z")
        self.data["toy"]["ref"] = 0
        res = await self.post({"car": {"model": "240Z"}})
        self.assertEqual(res.json()["car"], {})

    async def test_provider_errors(self):
        for status, expected in [(429, 429), (401, 502), (500, 502)]:
            self.status = status
            res = await self.post({"car": {"model": "240Z"}})
            self.assertEqual(res.status_code, expected)
            self.assertNotIn("restricted", res.text)
            self.assertNotIn(self.settings.key, res.text)

    async def test_request_limit(self):
        self.urls = []
        for _ in range(10):
            res = await self.post({"car": {"sku": "JBB66"}})
            self.assertEqual(res.status_code, 200)
        self.assertEqual((await self.post({"car": {"sku": "JBB66"}})).status_code, 429)
        self.assertEqual(len(self.calls), 10)


if __name__ == "__main__":
    unittest.main()
