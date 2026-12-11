import sys
import types
import wave
from pathlib import Path

import pytest

from readest_python.i18n import _ARABIC, _ENGLISH, _FRENCH, translate
from readest_python.speech import PiperQueueWorker, SpeechSegment, split_speech_text


def test_speech_segments_preserve_utf16_offsets_for_multilingual_text():
    text = "Hi! 😀\nمرحبا"

    segments = split_speech_text(text)

    assert [segment.text for segment in segments] == ["Hi!", "😀", "مرحبا"]
    assert [(segment.start, segment.end) for segment in segments] == [
        (0, 3),
        (4, 6),
        (7, 12),
    ]


def test_long_speech_segments_are_bounded_and_keep_text_order():
    text = "word " * 120

    segments = split_speech_text(text, maximum_length=24)

    assert all(len(segment.text) <= 24 for segment in segments)
    assert " ".join(segment.text for segment in segments) == text.strip()


def test_empty_speech_text_and_invalid_segment_size():
    assert split_speech_text(" \n ") == []
    with pytest.raises(ValueError, match="maximum_length"):
        split_speech_text("text", maximum_length=0)


def test_piper_worker_queues_synthesized_audio(monkeypatch):
    class FakeSynthesisConfig:
        def __init__(self, *, length_scale, sentence_silence):
            self.length_scale = length_scale
            self.sentence_silence = sentence_silence

    class FakeVoice:
        @classmethod
        def load(cls, _model_path):
            del _model_path
            return cls()

        def synthesize_wav(self, _text, output, *, syn_config):
            del _text
            assert syn_config.length_scale == 0.5
            output.setnchannels(1)
            output.setsampwidth(2)
            output.setframerate(22050)
            output.writeframes(b"\x00\x00")

    fake_piper = types.ModuleType("piper_tts")
    fake_piper.PiperVoice = FakeVoice
    fake_piper.SynthesisConfig = FakeSynthesisConfig
    monkeypatch.setitem(sys.modules, "piper_tts", fake_piper)
    worker = PiperQueueWorker(
        1,
        model_path=Path("voice.onnx"),
        segments=[(3, SpeechSegment("hello", 0, 5))],
        speed=2.0,
    )

    worker.run()

    segment_index, audio_path = worker.audio_queue.get_nowait()
    assert segment_index == 3
    with wave.open(str(audio_path), "rb") as audio_file:
        assert audio_file.getnframes() == 1
    audio_path.unlink()


@pytest.mark.parametrize(
    ("language", "key", "expected"),
    [
        ("en", "listen", "Listen"),
        ("fr", "listen", "Écouter"),
        ("ar", "listen", "استمع"),
    ],
)
def test_interface_strings_support_english_french_and_arabic(language, key, expected):
    assert translate(language, key) == expected


def test_translation_catalogs_cover_the_dashboard():
    dashboard_keys = {
        "welcome_title",
        "welcome_subtitle",
        "books_in_library",
        "continue_reading",
        "your_books",
        "back_to_library",
        "unknown_author",
    }

    for catalog in (_ENGLISH, _FRENCH, _ARABIC):
        assert dashboard_keys <= catalog.keys()
