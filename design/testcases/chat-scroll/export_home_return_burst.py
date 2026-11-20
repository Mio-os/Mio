"""Export the opt-in HomeReturnBurstTest results, including failed acceptance cases."""

import argparse
import csv
from pathlib import Path
import xml.etree.ElementTree as ET

SUMMARY = (
    "id viewport_px before_item_px first_item_px final_item_px first_has_final_glyph "
    "max_item_growth_px max_text_advance_px max_row_rebound_px max_text_retreat_px "
    "history_drift_px missing_history_frames missing_body_frames item_step_frame "
    "text_step_frame final_lines final_glyph_visible first_baseline_matches verdict"
).split()
FRAMES = "id frame viewport_px item_height_px visible_text_end_px line_count_at_viewport final_glyph_visible history_y_px".split()
KINDS = ("Empty", "Append", "Finish", "Split", "ChildLive", "ChildDone", "WrappedFirst", "WrappedAppend")


def export(xml_path, output_dir):
    suite = ET.parse(xml_path).getroot()
    summaries = {}
    frames = {}
    for line in suite.findtext("system-out", "").splitlines():
        tag, *fields = line.split("|")
        if tag == "BURST":
            if len(fields) != len(SUMMARY) or fields[0] in summaries:
                raise ValueError(f"Bad or duplicate summary: {line}")
            summaries[fields[0]] = fields
        elif tag == "BURST_FRAME":
            if len(fields) != len(FRAMES):
                raise ValueError(f"Bad frame: {line}")
            frames.setdefault(fields[0], []).append(fields)

    expected = {
        f"{kind}-{size}-{when}-{position}"
        for kind in KINDS for size in (7, 42, 112, 224)
        for when in (0, 1, 7, 17) for position in ("read", "tail")
    }
    focused = {"early", "late", "sparse", "foreground", "sparse-finish", "sparse-receipt", "sparse-stream", "immediate-return"}
    # Earlier archives contain only the original matrix. A current suite must also
    # produce every frame from each of the independently runnable focused cases.
    if any(case.get("name") == "departureAndSparseBaselines" for case in suite.iter("testcase")):
        expected.update(focused)
    if set(summaries) != expected or set(frames) != expected:
        raise ValueError(f"Incomplete matrix: {len(summaries)} summaries and {len(frames)} frame sequences")
    for key, sequence in frames.items():
        numbers = [int(row[1]) for row in sequence]
        if len(numbers) < 70 or numbers != list(range(1, len(numbers) + 1)):
            raise ValueError(f"Incomplete frame sequence for {key}")
        summary = dict(zip(SUMMARY, summaries[key]))
        previous_height, previous_end = max(0, int(sequence[0][3])), int(sequence[0][4])
        max_growth, max_advance, max_retreat, furthest_end = 0, 0, 0, previous_end
        for frame in sequence[1:]:
            height, end = max(0, int(frame[3])), int(frame[4])
            max_growth = max(max_growth, height - previous_height)
            max_advance = max(max_advance, end - previous_end)
            max_retreat = max(max_retreat, furthest_end - end)
            previous_height, previous_end = height, end
            furthest_end = max(furthest_end, end)
        recorded = tuple(int(summary[field]) for field in
                         ("max_item_growth_px", "max_text_advance_px", "max_text_retreat_px"))
        if recorded != (max_growth, max_advance, max_retreat):
            raise ValueError(f"Frame measurements disagree with summary for {key}")
    output_dir.mkdir(parents=True, exist_ok=True)
    with (output_dir / "cases.csv").open("w", newline="", encoding="utf-8-sig") as handle:
        writer = csv.writer(handle)
        writer.writerow(SUMMARY)
        writer.writerows(summaries.values())
    with (output_dir / "frames.csv").open("w", newline="", encoding="utf-8-sig") as handle:
        writer = csv.writer(handle)
        writer.writerow(FRAMES)
        for sequence in frames.values():
            writer.writerows(sequence)
    violations = sum(row[-1] != "ok" for row in summaries.values())
    print(f"{len(summaries)} cases, {sum(map(len, frames.values()))} frames, {violations} acceptance violations")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("xml", type=Path)
    parser.add_argument("output_dir", type=Path)
    args = parser.parse_args()
    export(args.xml, args.output_dir)
