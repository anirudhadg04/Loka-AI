# LOKA × AndroidControl Pipeline

Converts all episodes from Google Research's [`android_control`](https://github.com/google-research/google-research/tree/master/android_control) TFRecords into LOKA's `ScreenSnapshot` → `UiStepPlan` JSONL format, fine-tunes a compact LoRA planner, and serves an OpenAI-compatible `/v1/chat/completions` endpoint for `AndroidControlPlannerClient`.

## 1. Download AndroidControl Shards & `android_env`
```bash
pip install -r tools/android_control/requirements.txt
# Install android_env for accessibility_trees proto decoding:
git clone https://github.com/google-deepmind/android_env.git && pip install -e android_env
# Download TFRecords from gs://gresearch/android_control/
gsutil -m cp -r gs://gresearch/android_control ./data/android_control
```

## 2. Convert All Episodes to LOKA JSONL
```bash
python tools/android_control/convert_android_control.py \
  --input-glob "./data/android_control/*.tfrecord*" \
  --output-dir "./out/android_control"
```

## 3. Fine-Tune & Serve
```bash
python tools/android_control/train_lora.py \
  --train-file ./out/android_control/train.jsonl \
  --val-file ./out/android_control/val.jsonl \
  --output-dir ./out/loka-android-control-lora

LOKA_PLANNER_MODEL=./out/loka-android-control-lora uvicorn tools.android_control.serve_planner:app --host 0.0.0.0 --port 8080
```

## 4. Evaluate Predictions
```bash
python tools/android_control/convert_android_control.py \
  --eval-gold ./out/android_control/test.jsonl \
  --eval-pred ./out/android_control/preds.jsonl
```
