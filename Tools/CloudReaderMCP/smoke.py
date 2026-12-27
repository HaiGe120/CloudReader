"""Probe CloudReader over real MCP stdio. Control checks require an isolated demo library."""

import argparse
import asyncio
from contextlib import asynccontextmanager
from pathlib import Path
import sys

from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client

from cloudreader_mcp import DEFAULT_FILE, DEFAULT_PORT

DEMO = "0E7B7B49-9652-4E82-BA2E-84F58CC90D46"
READS = {"list_books", "current_book", "get_reading_progress"}
ALL = READS | {"open_book", "set_reading_position"}


@asynccontextmanager
async def client(path: Path, port: int, read_only: bool = False):
    params = StdioServerParameters(
        command=sys.executable,
        args=["-B", str(Path(__file__).resolve().with_name("cloudreader_mcp.py")),
              "--token-file", str(path.absolute()), "--port", str(port)]
             + (["--read-only"] if read_only else []),
    )
    async with stdio_client(params) as streams, ClientSession(*streams) as session:
        await session.initialize()
        names = {tool.name for tool in (await session.list_tools()).tools}
        if names != (READS if read_only else ALL):
            raise RuntimeError("Unexpected tools")
        yield session


def result(reply):
    if reply.isError or reply.structuredContent is None:
        raise RuntimeError(reply.content[0].text if reply.content else "No tool response")
    return reply.structuredContent


async def check(session, wait, demo, round_trip=False):
    print("READY", flush=True)
    async with asyncio.timeout(wait):
        while True:
            reply = await session.call_tool("list_books", {})
            if not reply.isError or "unavailable" not in reply.content[0].text:
                break
            await asyncio.sleep(.3)
    library = result(reply)
    result(await session.call_tool("current_book", {}))
    if not demo:
        if library["books"]:
            result(await session.call_tool("get_reading_progress", {"book_id": library["books"][0]["book_id"]}))
        print("PASS read-only metadata", flush=True)
        return

    if (library["total"] != 1 or len(library["books"]) != 1 or
            library["books"][0]["book_id"].upper() != DEMO or library["books"][0]["title"] != "The Open Shelf"):
        raise RuntimeError("Control checks require only the bundled demo book in a disposable library.")

    target = {"book_id": DEMO}

    async def progress():
        return result(await session.call_tool("get_reading_progress", target))["book"]

    old = await progress()
    print("Demo progress before open", old["percent"], flush=True)
    opened = result(await session.call_tool("open_book", target))
    print("Open response", opened["status"], flush=True)
    await asyncio.sleep(2.5)
    current = result(await session.call_tool("current_book", {}))["book"]
    if current is None or current["book_id"].upper() != DEMO:
        raise RuntimeError("Current book did not change to the demo.")

    for _ in range(2 if round_trip else 1):
        for attempt in range(3):
            before = await progress()
            percent = 20 if before["percent"] > 50 else 80
            move = {**target, "percent": percent, "expected_revision": before["revision"]}
            changed = await session.call_tool("set_reading_position", move)
            if not changed.isError or "conflict" not in changed.content[0].text:
                break
            await asyncio.sleep(.7)
        saved = result(changed)["book"]
        if abs(saved["percent"] - percent) > 1e-6 or saved["revision"] == before["revision"]:
            raise RuntimeError("Position or revision did not change")
        print("Position saved", saved["percent"], flush=True)
        await asyncio.sleep(1)
        fresh = await progress()
        if abs(fresh["percent"] - percent) > 3:
            raise RuntimeError(f"Position changed after reopening, got {fresh['percent']}")
        stale = await session.call_tool("set_reading_position", {**move, "percent": 5})
        if not stale.isError or "conflict" not in stale.content[0].text:
            raise RuntimeError("A stale move must return conflict")
        if abs((await progress())["percent"] - percent) > 3:
            raise RuntimeError("Stale move changed the position")
    print("PASS list, current, progress, open, set position, stale revision rejection", flush=True)


async def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=DEFAULT_PORT)
    parser.add_argument("--token-file", type=Path, default=DEFAULT_FILE)
    parser.add_argument("--demo", action="store_true", help="exercise writes on an isolated copy of the sample book")
    parser.add_argument("--round-trip", action="store_true", help="test movement in both directions with --demo")
    parser.add_argument("--wait", type=float, default=60, help="seconds to wait for a device to connect")
    args = parser.parse_args()
    if args.round_trip and not args.demo:
        parser.error("--round-trip requires --demo")
    async with client(args.token_file.expanduser(), args.port, not args.demo) as session:
        await check(session, args.wait, args.demo, args.round_trip)


if __name__ == "__main__":
    asyncio.run(main())
