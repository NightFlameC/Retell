from __future__ import annotations

from dataclasses import dataclass
from decimal import Decimal
from typing import Any
from uuid import UUID


@dataclass(frozen=True)
class Segment:
    seq: int
    start_ms: int
    end_ms: int
    text: str
    confidence: Decimal


@dataclass(frozen=True)
class Chunk:
    seq: int
    text: str
    source_refs: list[dict[str, Any]]


_TRANSCRIPT = [
    (0, 0, 18000, "同学们，上节课我们学了极限。今天先回忆一下：导数刻画的是函数在某一点的瞬时变化率，它是平均变化率在时间间隔趋近于零时的极限。", "0.94"),
    (1, 18000, 42000, "请注意，可导一定连续，但连续不一定可导。比如绝对值函数在原点连续，但左右导数不相等。", "0.91"),
    (2, 42000, 62000, "课件上有一处旧表述，我这里口头补充一下：判断可导除了看连续性，还要检查左右导数是否存在且相等。", "0.83"),
    (3, 62000, 80000, "最后看复合函数求导。链式法则的关键是设中间变量，先对外层求导，再乘以内层函数的导数。", "0.88"),
]


def build_segments(asset_id: UUID | None) -> list[Segment]:
    """Deterministic synthetic transcript. No real classroom content is stored here."""
    return [Segment(seq, start, end, text, Decimal(confidence))
            for seq, start, end, text, confidence in _TRANSCRIPT]


def build_chunks(asset_id: UUID | None) -> list[Chunk]:
    def ref(seq: int) -> dict[str, Any]:
        row = _TRANSCRIPT[seq]
        return {"kind": "TRANSCRIPT", "segmentSeq": row[0], "startMs": row[1], "endMs": row[2],
                "assetId": str(asset_id) if asset_id else None, "quote": row[3][:72]}

    return [
        Chunk(0, _TRANSCRIPT[0][3], [ref(0)]),
        Chunk(1, _TRANSCRIPT[1][3] + " " + _TRANSCRIPT[2][3], [ref(1), ref(2)]),
        Chunk(2, _TRANSCRIPT[3][3], [ref(3)]),
    ]
