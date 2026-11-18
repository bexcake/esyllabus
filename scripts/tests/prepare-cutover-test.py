"""Create a disposable Docker project under target; all credentials/data are fixtures."""
import base64
import hashlib
import hmac
import json
from pathlib import Path
import shutil
import time

root = Path(__file__).resolve().parents[2]
test = root / 'target' / 'bridge-cutover-test'
test.mkdir(parents=True, exist_ok=True)
(test / 'scripts').mkdir(exist_ok=True)
for name in ('bridge-cutover.sh', 'bridge-smoke.sh', 'check-bridge-status.py', 'reset-test-data.sql'):
    shutil.copy2(root / 'scripts' / name, test / 'scripts' / name)
shutil.copy2(Path(__file__).with_name('bridge-fixture.py'), test / 'bridge-fixture.py')
(test / 'control.json').write_text('normal', encoding='utf-8')
(test / '.env').write_text('COMPOSE_PROJECT_NAME=esyllabus-bridge-cutover-test\n', encoding='utf-8')
(test / 'docker-compose.prod.yml').write_text('''services:
  postgres:
    image: postgres:17.6-alpine
    environment:
      POSTGRES_DB: cutover_fixture
      POSTGRES_USER: fixture
      POSTGRES_PASSWORD: fixture-only
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U fixture -d cutover_fixture"]
      interval: 2s
      retries: 30
  fixture:
    image: python:3.12-alpine
    working_dir: /fixture
    volumes:
      - .:/fixture:ro
    command: ["python", "bridge-fixture.py"]
  app:
    image: eclipse-temurin:21-jre
    command: ["java", "-jar", "/app/app.jar"]
    volumes:
      - ../esyllabus-0.0.1-SNAPSHOT.jar:/app/app.jar:ro
    ports:
      - "127.0.0.1:18084:8080"
    depends_on:
      postgres:
        condition: service_healthy
    environment:
      DB_URL: jdbc:postgresql://postgres:5432/cutover_fixture
      DB_USER: fixture
      DB_PASSWORD: fixture-only
      DU_ENABLED: "true"
      DU_BASE_URL: http://fixture:8090
      DU_JWT_SECRET: dGVzdC1kdS1zZWNyZXQ=
      DU_CACHE_DATASET_VERSION: fixture-validation-v1
      MEGAPRO_DEMO_DATA_ENABLED: "false"
''', encoding='utf-8')
def encoded(value):
    return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip('=')
body = encoded({'alg': 'HS256', 'typ': 'JWT'}) + '.' + encoded(
    {'sub': 5001, 'email': 'fixture.instructor@example.test', 'exp': int(time.time()) + 14400})
token = body + '.' + base64.urlsafe_b64encode(hmac.new(b'test-du-secret', body.encode(), hashlib.sha256).digest()).decode().rstrip('=')
(test / 'fixture-token.txt').write_text(token, encoding='utf-8')
print('Prepared disposable synthetic test project:', test)
