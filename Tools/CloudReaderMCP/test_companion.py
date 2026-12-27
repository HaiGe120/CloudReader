"""Integration checks with disposable data and a paired WebSocket test double."""

import asyncio
from contextlib import asynccontextmanager
import json
import os
from pathlib import Path
import secrets
import socket
import sys
import tempfile
import unittest

import httpx
from mcp import ClientSession
from mcp.client.streamable_http import streamable_http_client
from websockets.asyncio.client import connect
from websockets.exceptions import InvalidStatus

from cloudreader_mcp import Progress, Reader, ReaderError, pairing_token
from smoke import DEMO, check, client, result


class PairingTest(unittest.TestCase):
    def test_create_once_and_validate(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "pair"
            token = pairing_token(path, True)
            self.assertEqual(len(token), 43)
            self.assertEqual(pairing_token(path, False), token)
            with self.assertRaises(FileExistsError):
                pairing_token(path, True)
            path.write_text("invalid")
            with self.assertRaises(ValueError):
                pairing_token(path, False)

    @unittest.skipIf(os.name == "nt", "Windows uses account ACLs")
    def test_only_owner_can_read(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "pair"
            pairing_token(path, True)
            link = path.with_suffix(".link")
            link.symlink_to(path)
            with self.assertRaises(ValueError):
                pairing_token(link, False)
            path.chmod(0o644)
            with self.assertRaises(ValueError):
                pairing_token(path, False)


class CompanionTest(unittest.IsolatedAsyncioTestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.file = Path(self.directory.name) / "pair"
        self.token = pairing_token(self.file, True)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.port = sock.getsockname()[1]

    def connect(self, token=None, path="/reader"):
        return connect(f"ws://127.0.0.1:{self.port}{path}", proxy=None,
                       additional_headers={"Authorization": "Bearer " + (token or self.token)})

    @asynccontextmanager
    async def launch(self, read_only=False):
        async with client(self.file, self.port, read_only) as session:
            yield session

    async def test_offline_bad_credentials_wrong_path_and_second_device(self):
        async with self.launch() as session:
            unavailable = await session.call_tool("current_book", {})
            self.assertTrue(unavailable.isError)
            self.assertIn("unavailable", unavailable.content[0].text)
            for token, path in ((secrets.token_urlsafe(32), "/reader"), (self.token, "/other"),
                                (self.token, "/reader?private=yes")):
                with self.assertRaises(InvalidStatus) as denied:
                    await self.connect(token, path)
                self.assertEqual(denied.exception.response.status_code, 401)
            async with self.connect():
                with self.assertRaises(InvalidStatus) as duplicate:
                    await self.connect()
                self.assertEqual(duplicate.exception.response.status_code, 409)

    async def test_read_only_server_and_invalid_inputs(self):
        async with self.launch(read_only=True) as session, self.connect() as socket:
            for name, values in (("list_books", {"limit": 101}), ("list_books", {"offset": -1}),
                                 ("get_reading_progress", {"book_id": "example"})):
                self.assertTrue((await session.call_tool(name, values)).isError)
            call = asyncio.create_task(session.call_tool("current_book", {}))
            message = json.loads(await socket.recv())
            self.assertEqual(message["op"], "current_book")
            await socket.send(json.dumps({"id": message["id"], "result": {"book": None}}))
            self.assertEqual(result(await call), {"book": None})

    async def test_app_authority_and_position_validation(self):
        async with self.launch() as session, self.connect() as socket:
            for value in (-0.1, 101, True, "30"):
                invalid = await session.call_tool("set_reading_position", {
                    "book_id": DEMO, "percent": value, "expected_revision": "1",
                })
                self.assertTrue(invalid.isError)
            command = asyncio.create_task(session.call_tool("open_book", {"book_id": DEMO}))
            request = json.loads(await socket.recv())
            self.assertEqual(request["op"], "open_book")
            await socket.send(json.dumps({"id": request["id"], "error": "read_only"}))
            response = await command
            self.assertTrue(response.isError)
            self.assertIn("read_only", response.content[0].text)

    async def test_unexpected_data_cannot_escape_the_bridge(self):
        async with self.launch() as session, self.connect() as socket:
            command = asyncio.create_task(session.call_tool("current_book", {}))
            request = json.loads(await socket.recv())
            await socket.send(json.dumps({"id": request["id"], "result": {"book": None, "path": "private"}}))
            response = await command
            self.assertTrue(response.isError)
            self.assertNotIn("private", response.content[0].text)
            await asyncio.wait_for(socket.wait_closed(), timeout=2)

    async def test_correlation(self):
        async with self.launch() as session, self.connect() as socket:
            command = asyncio.create_task(session.call_tool("current_book", {}))
            await socket.recv()
            await socket.send('{"id":"stale","result":{"book":null}}')
            self.assertTrue((await command).isError)
            await asyncio.wait_for(socket.wait_closed(), timeout=2)

    async def test_smoke_driver(self):
        async def device(socket):
            book = dict(title="The Open Shelf", book_id=DEMO, percent=15, revision="1", last_opened=None)
            async for raw in socket:
                request = json.loads(raw)
                operation = request["op"]
                output = {"book": book}
                if operation == "list_books":
                    self.assertEqual((request["offset"], request["limit"]), (0, 50))
                    output = {"books": [book], "total": 1}
                if operation == "open_book":
                    book.update(last_opened=1_790_000_000, revision="2")
                    output["status"] = "opening"
                if operation == "set_reading_position":
                    if book["revision"] != request["expected_revision"]:
                        await socket.send(json.dumps({"id": request["id"], "error": "conflict"}))
                        continue
                    book.update(percent=request["percent"], revision="3")
                    output["status"] = "position_saved"
                await socket.send(json.dumps({"id": request["id"], "result": output}))

        async with self.launch() as session:
            async with self.connect() as socket:
                task = asyncio.create_task(device(socket))
                await check(session, wait=2, demo=True)
            await task

    @asynccontextmanager
    async def persistent_companion(self):
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        key_file = self.file.with_name("client")
        key = pairing_token(key_file, True)
        url = f"http://127.0.0.1:{port}/mcp"
        child = await asyncio.create_subprocess_exec(
            sys.executable, "-B", str(Path(__file__).with_name("cloudreader_mcp.py")),
            "--token-file", str(self.file), "--port", str(self.port),
            "--http-port", str(port), "--client-token-file", str(key_file))
        try:
            async with asyncio.timeout(15), httpx.AsyncClient(trust_env=False) as http:
                while child.returncode is None:
                    try:
                        self.assertEqual((await http.get(url)).status_code, 401)
                        break
                    except httpx.ConnectError:
                        await asyncio.sleep(.1)
                else:
                    self.fail("Persistent MCP companion exited during startup")
            yield url, {"Authorization": "Bearer " + key}
        finally:
            if child.returncode is None:
                child.terminate()
            await asyncio.wait_for(child.wait(), timeout=5)

    async def test_persistent_client_credentials_and_origin(self):
        async with self.persistent_companion() as (url, headers), httpx.AsyncClient(trust_env=False) as http:
            for token in (self.token, secrets.token_urlsafe(32)):
                denied = await http.post(url, headers={"Authorization": "Bearer " + token})
                self.assertEqual(denied.status_code, 401)
            for name, value in (("Host", "example.org"), ("Origin", "https://example.org")):
                response = await http.post(url, headers={**headers, name: value})
                self.assertEqual(response.status_code, 403)
                self.assertNotIn("access-control-allow-origin", response.headers)
            self.assertEqual((await http.post(url + "?key=test", headers=headers)).status_code, 404)

    async def test_independent_http_clients_keep_one_device_connection(self):
        async def read_once(url, headers):
            async with httpx.AsyncClient(headers=headers, trust_env=False) as http:
                async with streamable_http_client(url, http_client=http) as (rx, tx, _):
                    async with ClientSession(rx, tx) as session:
                        await session.initialize()
                        return result(await session.call_tool("current_book", {}))["book"]

        async with self.persistent_companion() as (url, headers), self.connect() as device:
            for i in range(2):
                call = asyncio.create_task(read_once(url, headers))
                message = json.loads(await asyncio.wait_for(device.recv(), timeout=10))
                self.assertEqual(message["op"], "current_book")
                book = dict(book_id=DEMO, title="The Open Shelf", percent=i * 20, revision=str(i), last_opened=None)
                await device.send(json.dumps({"id": message["id"], "result": {"book": book}}))
                self.assertEqual(await call, book)

    async def test_timeout_closes_without_retry(self):
        class Unresponsive:
            sends = 0
            closed = False

            async def send(self, _):
                self.sends += 1

            async def recv(self):
                await asyncio.sleep(30)

            async def close(self, code):
                self.closed = True

        reader = Reader(self.token, timeout=.03)
        reader.peer = Unresponsive()
        with self.assertRaisesRegex(ReaderError, "unavailable"):
            await reader.call("set_reading_position", Progress, book_id=DEMO, percent=10, expected_revision="2")
        self.assertEqual(reader.peer.sends, 1)
        self.assertTrue(reader.peer.closed)


if __name__ == "__main__":
    unittest.main()
