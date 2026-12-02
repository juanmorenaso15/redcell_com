FROM python:3.11-slim-bookworm

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    CHROME_BIN=/usr/bin/chromium \
    CHROMEDRIVER_BIN=/usr/bin/chromedriver \
    CHROME_PROFILE_DIR=/app/data/chrome-profile \
    QR_PATH=/app/data/qr.png \
    HEADLESS=true \
    HOME=/home/app

RUN apt-get update && apt-get install -y --no-install-recommends \
    chromium \
    chromium-driver \
    fonts-liberation \
    ca-certificates \
    && rm -rf /var/lib/apt/lists/*

# El servicio no necesita privilegios de root
RUN useradd --system --uid 10001 --create-home --home-dir /home/app app

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY src ./src

# La sesion de WhatsApp vive en este volumen: sin el, cada reinicio obligaria a vincular de nuevo.
RUN mkdir -p /app/data/chrome-profile && chown -R app:app /app/data
VOLUME /app/data

USER app

EXPOSE 8095

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD python -c "import os,urllib.request; urllib.request.urlopen('http://127.0.0.1:%s/health' % os.getenv('PORT','8095'), timeout=4)"

CMD ["sh", "-c", "exec uvicorn src.main:app --host 0.0.0.0 --port ${PORT:-8095}"]
