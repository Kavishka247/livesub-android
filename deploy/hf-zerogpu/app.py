import gradio as gr
import spaces
import torch
from transformers import pipeline

MODEL_ID = "google/translategemma-4b-it"

# Load at module level as required by ZeroGPU Spaces.
translator = pipeline(
    "image-text-to-text",
    model=MODEL_ID,
    device="cuda",
    dtype=torch.bfloat16,
)

@spaces.GPU(duration=90)
def translate(text, source_code, target_code):
    text = str(text or "").strip()
    if not text:
        raise gr.Error("Enter text to translate.")
    if source_code == target_code:
        return text
    messages = [{
        "role": "user",
        "content": [{
            "type": "text",
            "source_lang_code": source_code,
            "target_lang_code": target_code,
            "text": text,
        }],
    }]
    result = translator(text=messages, max_new_tokens=256)
    generated = result[0]["generated_text"]
    translated = generated[-1]["content"] if isinstance(generated, list) else str(generated)
    translated = str(translated).strip()
    if not translated:
        raise gr.Error("TranslateGemma returned an empty result.")
    return translated

languages = [
    ("English", "en"), ("Sinhala", "si"), ("Tamil", "ta"),
    ("Malayalam", "ml"), ("Hindi", "hi"), ("French", "fr"),
    ("Spanish", "es"), ("German", "de"), ("Japanese", "ja"),
    ("Arabic", "ar"), ("Chinese", "zh"), ("Portuguese", "pt"),
]

demo = gr.Interface(
    fn=translate,
    inputs=[
        gr.Textbox(label="Text to translate", lines=4),
        gr.Dropdown(choices=[(name, code) for name, code in languages], value="en", label="Source language"),
        gr.Dropdown(choices=[(name, code) for name, code in languages], value="si", label="Target language"),
    ],
    outputs=gr.Textbox(label="Translation", lines=4),
    title="LiveSub – TranslateGemma 4B test",
    description="Temporary model test endpoint. Language pairs must be validated before production use.",
    api_name="translate",
)

if __name__ == "__main__":
    demo.queue().launch()
