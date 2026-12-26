---
title: LiveSub TranslateGemma 4B Test
emoji: 🌐
colorFrom: blue
colorTo: green
sdk: gradio
sdk_version: 5.23.1
python_version: 3.10
app_file: app.py
suggested_hardware: zero
---

# LiveSub TranslateGemma 4B test server

This Space is a temporary evaluation endpoint for LiveSub, not a guaranteed production server.

## Required first step
Sign in to Hugging Face and accept Google's Gemma usage conditions on:
https://huggingface.co/google/translategemma-4b-it

Then create a new Gradio Space, select **ZeroGPU** hardware, and upload the files in this folder.

ZeroGPU is quota-limited. Free accounts have a small daily GPU allowance, so this is only for short tests and cannot provide unlimited or 24/7 LiveSub service.

The Space exposes the Gradio API endpoint `/gradio_api/call/translate`.
