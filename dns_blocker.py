#!/usr/bin/env python3
"""DNS ad blocker for the TV.

Blocks the names in rules.txt and in a public blocklist, and forwards every other lookup.

    python dns_blocker.py                              try it on this computer, on port 5399
    python dns_blocker.py --listen 0.0.0.0 --port 53   serve your home network and Tailscale
"""

import argparse
import ipaddress
import logging
import re
import socket
import sys
from http.client import HTTPException
from pathlib import Path
from urllib.request import urlopen

from dnslib import AAAA, QTYPE, RCODE, RR, A, DNSError, DNSRecord
from dnslib.server import DNSHandler, DNSLogger, DNSServer

HERE = Path(__file__).resolve().parent
ADGUARD_LIST = "https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt"
UPSTREAMS = ("1.1.1.1", "8.8.8.8")
TIMEOUT = 2  # seconds to wait for each upstream server

# Reads "||name^", "0.0.0.0 name" and a bare "name". "@@" in front means always allow it.
RULE = re.compile(
    r"(@@)?(?:\|\||(?:0\.0\.0\.0|127\.0\.0\.1)\s+)?((?:[\w-]+\.)+[\w-]+)\^?(?:\$important)?\|?"
)
COMMENT = re.compile(r"(?:^|\s)#.*")


def parse_rules(text):
    """Return the blocked names, the allowed names and how many rules were in other formats."""
    block, allow, skipped = set(), set(), 0
    for line in text.lower().splitlines():
        line = COMMENT.sub("", line).strip()
        if not line or line[0] in "![":
            continue
        rule = RULE.fullmatch(line)
        if rule:
            (allow if rule[1] else block).add(rule[2])
        else:
            skipped += 1
    return block, allow, skipped


def covering_rule(name, names):
    """Return the entry that covers a name: the name itself or one of its parent domains."""
    while name:
        if name in names:
            return name
        name = name.partition(".")[2]
    return None


class Rules:
    """rules.txt has the last word. The public list decides the rest."""

    def __init__(self, own, public):
        self.sources = (own, public)

    def blocked_by(self, name):
        for block, allow in self.sources:
            if covering_rule(name, allow):
                return None
            rule = covering_rule(name, block)
            if rule:
                return rule
        return None


def download_list(url):
    """Return a public blocklist, or the copy from last time if the download fails."""
    copy = HERE / "blocklists" / re.sub(r"\W+", "-", url)
    try:
        with urlopen(url, timeout=30) as reply:
            text = reply.read().decode("utf-8", "replace")
        if not parse_rules(text)[0]:
            raise OSError("it contains no rules")
        copy.parent.mkdir(exist_ok=True)
        copy.write_text(text, encoding="utf-8")
        return text
    except (OSError, HTTPException) as error:
        fallback = "using the last copy" if copy.exists() else "continuing without it"
        logging.warning("Couldn't download %s (%s), %s", url, error, fallback)
        return copy.read_text(encoding="utf-8") if copy.exists() else ""


def forward(query, tcp):
    """Ask each upstream server in turn and return the first answer unchanged."""
    for server in UPSTREAMS:
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_STREAM if tcp else socket.SOCK_DGRAM) as s:
                s.settimeout(TIMEOUT)
                s.connect((server, 53))  # so only this server can answer
                if tcp:
                    s.sendall(len(query).to_bytes(2, "big") + query)
                    with s.makefile("rb") as stream:
                        answer = stream.read(int.from_bytes(stream.read(2), "big"))
                else:
                    s.send(query)
                    answer = s.recv(65535)
        except OSError:
            continue
        if answer[:2] == query[:2]:  # the id that ties an answer to its question
            return answer
    return None


def nowhere(query):
    """Answer a blocked name with an empty address, so apps fail at once instead of waiting."""
    reply = query.reply()
    address = {QTYPE.A: A("0.0.0.0"), QTYPE.AAAA: AAAA("::")}.get(query.q.qtype)
    if address:
        reply.add_answer(RR(query.q.qname, query.q.qtype, rdata=address, ttl=60))
    return reply.pack()


def failed(query):
    reply = query.reply()
    reply.header.rcode = RCODE.SERVFAIL
    return reply.pack()


class Handler(DNSHandler):
    def get_reply(self, data):
        client = self.client_address[0]
        if ipaddress.ip_address(client).is_global:
            raise DNSError("only private networks and Tailscale are served")
        query = DNSRecord.parse(data)
        name = str(query.q.qname).rstrip(".").lower()
        rule = self.server.resolver.blocked_by(name)
        if rule:
            verdict, answer = "BLOCKED", nowhere(query)
        else:
            verdict, answer = "ok", forward(data, self.protocol == "tcp")
            if answer is None:
                verdict, answer = "FAILED", failed(query)
        logging.info("%-7s %s %s (%s)", verdict, name, QTYPE[query.q.qtype], client)
        return answer


def main():
    parser = argparse.ArgumentParser(description="DNS ad blocker for the TV.")
    parser.add_argument("--listen", default="127.0.0.1", metavar="ADDRESS",
                        help="address to serve; 0.0.0.0 means every network (default: %(default)s)")
    parser.add_argument("--port", type=int, default=5399,
                        help="53 is the port that devices expect (default: %(default)s)")
    parser.add_argument("--lists", nargs="*", default=[ADGUARD_LIST], metavar="URL",
                        help="public blocklists to use; leave empty for rules.txt only")
    args = parser.parse_args()
    logging.basicConfig(stream=sys.stdout, level=logging.INFO,
                        format="%(asctime)s %(message)s", datefmt="%H:%M:%S")

    own_block, own_allow, own_skipped = parse_rules((HERE / "rules.txt").read_text(encoding="utf-8"))
    if own_skipped:
        logging.warning("rules.txt has %d lines I can't read", own_skipped)
    block, allow, skipped = parse_rules("\n".join(download_list(url) for url in args.lists))
    logging.info("rules.txt: %d blocked, %d allowed. Public lists: %d blocked, %d allowed, %d unsupported",
                 len(own_block), len(own_allow), len(block), len(allow), skipped)

    rules = Rules((own_block, own_allow), (block, allow))
    errors = DNSLogger("error", prefix=False, logf=logging.info)
    try:
        udp, tcp = (DNSServer(rules, args.listen, args.port, tcp=tcp, handler=Handler, logger=errors)
                    for tcp in (False, True))
    except PermissionError:
        sys.exit(f"Not allowed to use port {args.port}. On Linux, run this with sudo. "
                 "On a Mac, add --listen 0.0.0.0.")
    except OSError as error:
        sys.exit(f"Can't listen on {args.listen} port {args.port}: {error.strerror}")
    logging.info("Listening on %s port %d. Press Ctrl+C to stop.", args.listen, args.port)
    tcp.start_thread()
    try:
        udp.start()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
