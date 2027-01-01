"""Forward Gradle output, recording just failing tasks, source locations and compiler symbols."""
import os
from pathlib import Path
import re
import sys


def collect(lines):
    location = re.compile(r"([\w.-]+\.(?:java|kt|kts|tlgen|cpp|cc|hpp|h|c|xml|gradle)):(\d+)(?::\d+)?:? (?:fatal )?(?:error: )?(.+)")
    symbol = re.compile(r"(?:symbol|location):\s+(?:class|method|variable|package|interface|constructor)\s+([\w.$]+)")
    records = {}
    context = 0
    for line in lines:
        sys.stdout.write(line)
        line = line.strip()
        if re.fullmatch(r"> Task [:\w.\[\]-]+ FAILED", line):
            records[line] = None
        if ("error:" in line.lower() or "Build file " in line) and (match := re.search(r"\b(build\.gradle|class\.pxi|Reflector\.java)['\s:]*(?:line: )?(\d+)\b", line)):
            records[f"{match[1]}:{match[2]}"] = None
        for reason in ("Could not find method", "Could not get unknown property", "No signature of method",
                       "Execution failed for task", "No space left on device", "Could not resolve all files",
                       "Could not compile build file", "Gradle build daemon disappeared unexpectedly"):
            if reason in line:
                records[reason] = None
        if len(records) >= 800:
            continue
        if ("error:" in line or line.startswith("e: ") or ".tlgen:" in line) and (match := location.search(line)):
            path, number, detail = match.groups()
            # No raw source lines, environment values, command arguments or absolute paths.
            reason = next((s for s in ("cannot find symbol", "incompatible types", "method does not override", "no suitable method", "unresolved reference", "type mismatch", "cannot be applied", "has private access", "is not abstract", "cannot inherit", "cannot be converted", "cannot be instantiated", "is already defined", "no member named", "undefined reference") if s in detail.lower()), "error")
            records[f"{path}:{number} {reason}"] = None
            context = 5
        elif context > 0:
            context -= 1
            if match := symbol.match(line):
                records[f"  {match[0][:120]}"] = None
    return records


if __name__ == "__main__":
    errors = collect(sys.stdin)
    if errors and os.environ.get("DEVICE_TESTS") == "true":
        out = Path(os.environ["RUNNER_TEMP"]) / "nagram-device-tests"
        out.mkdir(exist_ok=True)
        (out / "build.txt").write_text(os.environ["GITHUB_SHA"] + "\n" + "\n".join(errors) + "\n", encoding="utf8")
        for record in list(errors)[:10]:
            print("::error::" + record.strip())
