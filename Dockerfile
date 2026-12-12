FROM python:3.11-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    HF_HOME=/data/.cache/huggingface \
    LIVESUB_CPU_THREADS=2 \
    PORT=7860

WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends git libgomp1 && rm -rf /var/lib/apt/lists/*

COPY backend/requirements.txt /app/requirements.txt
RUN pip install --index-url https://download.pytorch.org/whl/cpu "torch>=2.5.1" && \
    pip install -r /app/requirements.txt

COPY backend/ /app/
EXPOSE 7860
CMD ["sh", "-c", "uvicorn free_cpu_app:app --host 0.0.0.0 --port ${PORT:-7860}"]
