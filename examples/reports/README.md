# Reference reports (M7)

`observatory report` outputs on the synthetic example sessions.
Regenerate with:

```sh
python3 cli/observatory.py report examples/session-synthetic-incidents.jsonl --out examples/reports/report-incidents.md
python3 cli/observatory.py report examples/session-synthetic-worldgen.jsonl --out examples/reports/report-worldgen.md
python3 cli/observatory.py report examples/session-synthetic-memory.jsonl --out examples/reports/report-memory.md
```

Findings in these files validate the detectors; they are not findings
about any real modpack.
