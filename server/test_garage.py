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
    annotations = [{"type": "url_citation", "url": url} for url in urls]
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
        self.status = 200
        self.settings = garage.Settings("T" * 36, "K" * 40)

        def upstream(request):
            self.assertEqual(str(request.url), garage.API)
            self.assertEqual(request.headers["Authorization"], "Bearer " + self.settings.key)
            self.calls.append(json.loads(request.content))
            if self.status != 200:
                return httpx.Response(self.status, text="restricted error description")
            result = (message("toy [1], car [2]", self.urls) if "tools" in self.calls[-1]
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

    async def test_jpegs_without_exif(self):
        res = await self.post({"images": [jpeg(), jpeg()]})
        self.assertEqual(res.status_code, 200)
        content = self.calls[0]["input"][0]["content"]
        self.assertEqual(len(content), 3)
        for item in content[1:]:
            self.assertEqual(item["type"], "input_image")
            raw = base64.b64decode(item["image_url"].split(",")[1])
            self.assertNotIn(b"private note", raw)
        self.assertNotIn("image_url", self.calls[1]["input"])

    async def test_bad_payloads(self):
        for req in (None, {}, {"car": {"model": 1}}, {"images": ["!"]},
                    {"images": ["YWJj"]}, {"images": [jpeg()] * 3},
                    {"car": {"sku": "https://example.com/"}}, {"car": {"model": "x" * 161}}):
            res = await self.post(req if req is not None else [])
            self.assertEqual(res.status_code, 422)
        self.assertEqual(self.calls, [])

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
