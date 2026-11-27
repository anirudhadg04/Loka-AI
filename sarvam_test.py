import os
from pathlib import Path
from sarvamai import SarvamAI


def load_env(path: str = ".env") -> None:
    env_file = Path(path)
    if not env_file.exists():
        return
    for line in env_file.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        os.environ.setdefault(key.strip(), value.strip())


def main() -> None:
    load_env()
    api_key = os.environ.get("SARVAM_API_KEY")
    if not api_key:
        raise RuntimeError("SARVAM_API_KEY is missing from environment/.env")

    audio_path = Path("test_sample.wav")
    if not audio_path.exists():
        raise FileNotFoundError("test_sample.wav not found")

    client = SarvamAI(api_subscription_key=api_key)
    with audio_path.open("rb") as f:
        response = client.speech_to_text.transcribe(
            file=f,
            model="saaras:v4",
            language_code="unknown",
            mode="codemix",
        )

    print("language_code:", getattr(response, "language_code", None))
    print("transcript:", getattr(response, "transcript", None))


if __name__ == "__main__":
    main()
