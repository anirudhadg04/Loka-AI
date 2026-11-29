FROM python:3.12-slim

WORKDIR /app

# Copy the Loka AI web companion server and static UI
COPY web/ /app/web/

# Persist SQLite notes/reminders inside /app/data
RUN mkdir -p /app/data

ENV PORT=3000 \
    LOKA_DB_PATH=/app/data/loka.db \
    PYTHONUNBUFFERED=1

EXPOSE 3000

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:3000/api/health')" || exit 1

CMD ["python", "/app/web/server.py"]
