#!/usr/bin/env python3
"""Prepare the pinned YOLO model for a personal offline APK."""

import argparse
import hashlib
import importlib
import os
from pathlib import Path
import shutil
import tempfile
from urllib.request import urlopen

REVISION = "6da007263c51cf5a44a3c06ea840030ff72ce678"
PROJECT = "https://github.com/TeogopK/Playing-Cards-Object-Detection"
MODEL_SOURCE = (
    "https://raw.githubusercontent.com/TeogopK/Playing-Cards-Object-Detection/"
    f"{REVISION}/final_models/yolov8m_synthetic.pt"
)
CHECKPOINT_SHA256 = "0b408029b1241b2489217f89b63f153d81cb0fc6a035361a87bc6e7dac5c62c9"
SIZE = 416
TRUSTED = {
    "builtins.set",
    "ultralytics.nn.tasks.DetectionModel",
    "ultralytics.nn.modules.conv.Conv",
    "ultralytics.nn.modules.conv.Concat",
    "ultralytics.nn.modules.block.C2f",
    "ultralytics.nn.modules.block.Bottleneck",
    "ultralytics.nn.modules.block.SPPF",
    "ultralytics.nn.modules.block.DFL",
    "ultralytics.nn.modules.head.Detect",
    "torch.nn.modules.container.Sequential",
    "torch.nn.modules.container.ModuleList",
    "torch.nn.modules.conv.Conv2d",
    "torch.nn.modules.batchnorm.BatchNorm2d",
    "torch.nn.modules.activation.SiLU",
    "torch.nn.modules.pooling.MaxPool2d",
    "torch.nn.modules.upsampling.Upsample",
}

def export(checkpoint):
    import torch
    from ultralytics import YOLO

    torch.set_num_threads(2)
    required = set(torch.serialization.get_unsafe_globals_in_checkpoint(checkpoint))
    if not required <= TRUSTED:
        raise ValueError(f"Unexpected checkpoint objects: {sorted(required - TRUSTED)}")
    allowed = []
    for name in sorted(required):
        module, cls = name.rsplit(".", 1)
        allowed.append((getattr(importlib.import_module(module), cls), name))
    with torch.serialization.safe_globals(allowed):
        model = YOLO(str(checkpoint), task="detect")
    expected = [rank + suit for rank in ("10", *"23456789", "A", "J", "K", "Q") for suit in "cdhs"]
    if list(model.names.values()) != expected:
        raise ValueError("Unexpected class order")
    return Path(model.export(format="onnx", imgsz=SIZE, opset=17, dynamic=False,
                             simplify=False, device="cpu"))

def quantize(model, output, images):
    import cv2
    import numpy as np
    from onnxruntime.quantization import CalibrationDataReader, QuantFormat, QuantType, quantize_static

    cv2.setNumThreads(1)
    class Gallery(CalibrationDataReader):
        def __init__(self):
            self.paths = iter(images)

        def get_next(self):
            path = next(self.paths, None)
            if path is None:
                return None
            pixels = cv2.imread(str(path))
            if pixels is None:
                raise ValueError(f"Cannot decode calibration image {path}")
            height, width = pixels.shape[:2]
            scale = SIZE / max(width, height)
            width, height = max(1, round(width * scale)), max(1, round(height * scale))
            left, top = (SIZE - width) // 2, (SIZE - height) // 2
            canvas = np.full((SIZE, SIZE, 3), 114, dtype=np.uint8)
            canvas[top:top + height, left:left + width] = cv2.resize(
                pixels, (width, height), interpolation=cv2.INTER_LINEAR
            )[:, :, ::-1]
            values = np.ascontiguousarray(canvas.transpose(2, 0, 1)[None], dtype=np.float32) / 255
            return {"images": values}

    quantize_static(model, output, Gallery(), op_types_to_quantize=["Conv"], per_channel=True,
                    quant_format=QuantFormat.QDQ, activation_type=QuantType.QUInt8, weight_type=QuantType.QInt8)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--checkpoint", type=Path, help="Use a local copy of the pinned checkpoint")
    parser.add_argument("--calibration", type=Path, nargs="*", help="Representative image directories for INT8")
    args = parser.parse_args()
    args.destination.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(dir=args.destination) as temporary:
        stage = Path(temporary)
        checkpoint = stage / "yolov8m_synthetic.pt"
        if args.checkpoint:
            shutil.copyfile(args.checkpoint, checkpoint)
        else:
            with urlopen(MODEL_SOURCE, timeout=60) as response, checkpoint.open("wb") as output:
                shutil.copyfileobj(response, output)
        with checkpoint.open("rb") as source:
            if hashlib.file_digest(source, "sha256").hexdigest() != CHECKPOINT_SHA256:
                raise ValueError("Checkpoint checksum mismatch")
        os.environ["TORCH_FORCE_WEIGHTS_ONLY_LOAD"] = "1"
        os.environ.setdefault("YOLO_CONFIG_DIR", str(stage / "settings"))
        os.environ.setdefault("YOLO_AUTOINSTALL", "false")
        os.environ.setdefault("OMP_NUM_THREADS", "2")
        model = export(checkpoint)

        asset = stage / "card-reader.onnx"
        images = [file for directory in args.calibration or [] for file in sorted(directory.iterdir())
                  if file.is_file() and file.suffix.lower() in {".jpg", ".jpeg", ".png"}]
        if args.calibration and not images:
            raise ValueError("No calibration images found")
        if images:
            quantize(model, asset, images)
        else:
            shutil.move(model, asset)

        from importlib.metadata import distribution
        package = distribution("ultralytics")
        license_path = next(path for path in package.files if str(path).endswith(".dist-info/licenses/LICENSE"))
        shutil.copyfile(package.locate_file(license_path), stage / "YOLO-AGPL-3.0.txt")
        (stage / "YOLO-source.txt").write_text(
            f"YOLOv8m card index model\n{PROJECT}/tree/{REVISION}\n"
            f"Checkpoint: {MODEL_SOURCE}\nCheckpoint SHA-256: {CHECKPOINT_SHA256}\n"
            f"License declared by the checkpoint: AGPL-3.0\n"
            f"Conversion: fixed {SIZE}×{SIZE} ONNX, opset 17"
            + (", INT8 convolution (QDQ)." if images else ", float32.") + "\n",
            encoding="utf-8",
        )
        for filename in ("card-reader.onnx", "YOLO-AGPL-3.0.txt", "YOLO-source.txt"):
            os.replace(stage / filename, args.destination / filename)

if __name__ == "__main__":
    main()
