from __future__ import annotations

import importlib
import os
import queue
import re
import tempfile
import wave
from dataclasses import dataclass
from pathlib import Path
from threading import Event

from PySide6.QtCore import QThread, Signal


@dataclass(frozen=True, slots=True)
class SpeechSegment:
    text: str
    start: int
    end: int


def _qt_offset(text: str, index: int) -> int:
    return len(text[:index].encode("utf-16-le")) // 2


def split_speech_text(text: str, maximum_length: int = 220) -> list[SpeechSegment]:
    if maximum_length < 1:
        raise ValueError("maximum_length must be positive")

    segments: list[SpeechSegment] = []
    start = 0
    boundaries = re.finditer(r"(?<=[.!?؟。！？])\s+|\n+", text)
    spans = [(match.start(), match.end()) for match in boundaries]
    spans.append((len(text), len(text)))

    def append_span(span_start: int, span_end: int) -> None:
        while span_start < span_end and text[span_start].isspace():
            span_start += 1
        while span_end > span_start and text[span_end - 1].isspace():
            span_end -= 1

        while span_start < span_end:
            chunk_end = min(span_start + maximum_length, span_end)
            if chunk_end < span_end:
                space = text.rfind(" ", span_start, chunk_end + 1)
                newline = text.rfind("\n", span_start, chunk_end + 1)
                split_at = max(space, newline)
                if split_at > span_start + maximum_length // 2:
                    chunk_end = split_at
            while chunk_end > span_start and text[chunk_end - 1].isspace():
                chunk_end -= 1
            if chunk_end == span_start:
                chunk_end = min(span_start + maximum_length, span_end)
            segments.append(
                SpeechSegment(
                    text=text[span_start:chunk_end],
                    start=_qt_offset(text, span_start),
                    end=_qt_offset(text, chunk_end),
                )
            )
            span_start = chunk_end
            while span_start < span_end and text[span_start].isspace():
                span_start += 1

    for boundary_start, boundary_end in spans:
        append_span(start, boundary_start)
        start = boundary_end
    return segments


class PiperQueueWorker(QThread):
    segment_available = Signal(int)
    synthesis_failed = Signal(int, str)
    _QUEUE_CAPACITY = 2

    def __init__(
        self,
        token: int,
        model_path: Path,
        segments: list[tuple[int, SpeechSegment]],
        speed: float,
        parent=None,
    ) -> None:
        super().__init__(parent)
        self.token = token
        self.model_path = model_path
        self.segments = segments
        self.speed = speed
        self.audio_queue: queue.Queue[tuple[int, Path]] = queue.Queue(
            maxsize=self._QUEUE_CAPACITY
        )
        self._stop_requested = Event()

    def cancel(self) -> None:
        self._stop_requested.set()

    def _enqueue_audio(self, item: tuple[int, Path]) -> bool:
        while not self._stop_requested.is_set():
            try:
                self.audio_queue.put(item, timeout=0.1)
                return True
            except queue.Full:
                continue
        return False

    def run(self) -> None:
        try:
            piper_tts = importlib.import_module("piper_tts")
            voice = piper_tts.PiperVoice.load(str(self.model_path))
            config = piper_tts.SynthesisConfig(
                length_scale=1.0 / self.speed,
                sentence_silence=0.08,
            )
            for index, segment in self.segments:
                if self._stop_requested.is_set():
                    return
                descriptor, filename = tempfile.mkstemp(suffix=".wav")
                os.close(descriptor)
                audio_path = Path(filename)
                try:
                    with wave.open(str(audio_path), "wb") as output:
                        voice.synthesize_wav(
                            segment.text,
                            output,
                            syn_config=config,
                        )
                except Exception:
                    audio_path.unlink(missing_ok=True)
                    raise
                if not self._enqueue_audio((index, audio_path)):
                    audio_path.unlink(missing_ok=True)
                    return
                self.segment_available.emit(self.token)
        except Exception as exc:
            self.synthesis_failed.emit(self.token, str(exc))
