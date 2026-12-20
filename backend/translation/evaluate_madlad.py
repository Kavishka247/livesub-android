"""Temporary multilingual translation evaluation for MADLAD-400-3B-MT.

Run on a Colab GPU; model weights are downloaded to the Colab runtime, not the phone.
This is an evaluation script only. It does not change LiveSub's production engine.
"""
import torch
from transformers import AutoTokenizer, AutoModelForSeq2SeqLM

MODEL_ID = "google/madlad400-3b-mt"
TESTS = [
    ("si", "The future belongs to those who believe in the beauty of their dreams."),
    ("ta", "The future belongs to those who believe in the beauty of their dreams."),
    ("es", "The future belongs to those who believe in the beauty of their dreams."),
    ("fr", "The future belongs to those who believe in the beauty of their dreams."),
    ("de", "The future belongs to those who believe in the beauty of their dreams."),
    ("hi", "The future belongs to those who believe in the beauty of their dreams."),
    ("ja", "The future belongs to those who believe in the beauty of their dreams."),
    ("ar", "The future belongs to those who believe in the beauty of their dreams."),
    ("si", "Good morning. How are you? I am happy to see you."),
    ("ta", "Good morning. How are you? I am happy to see you."),
]

def main():
    if not torch.cuda.is_available():
        raise SystemExit("A CUDA GPU runtime is required for this evaluation.")
    print("GPU:", torch.cuda.get_device_name(0))
    print("Loading MADLAD-400-3B-MT into the remote runtime...")
    tokenizer = AutoTokenizer.from_pretrained(MODEL_ID)
    model = AutoModelForSeq2SeqLM.from_pretrained(
        MODEL_ID,
        torch_dtype=torch.float16,
        device_map="auto",
    )
    model.eval()
    print("Model loaded. Running pair tests...")
    for target, source_text in TESTS:
        prompt = f"<2{target}> {source_text}"
        batch = tokenizer(prompt, return_tensors="pt")
        batch = {k: v.to(model.device) for k, v in batch.items()}
        with torch.inference_mode():
            generated = model.generate(
                **batch,
                max_new_tokens=128,
                num_beams=4,
                do_sample=False,
            )
        result = tokenizer.decode(generated[0], skip_special_tokens=True).strip()
        print(f"\n[{target}] {source_text}\n=> {result}")

if __name__ == "__main__":
    main()
