"""Synthetic Bridge for local cutover/rollback verification; never production data."""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import urlparse

control = Path('/fixture/control.json')
last_control = None
school_requests = 0

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        global last_control, school_requests
        mode = control.read_text() if control.exists() else 'normal'
        if mode != last_control:
            school_requests = 0
            last_control = mode
        path = urlparse(self.path).path
        if path == '/api/v1/schools':
            school_requests += 1
        if 'fail-after-first' in mode and school_requests > 1:
            self.send_response(503)
            self.end_headers()
            return
        school = {'id': 7, 'schoolNameEn': 'Synthetic verification school', 'status': True,
                  'schoolHead': {'employeeId': 1001, 'userId': 5001, 'email': 'fixture.instructor@example.test'}}
        employee = {'employeeId': 1001, 'userId': 5001, 'email': 'fixture.instructor@example.test',
                    'firstName': 'Synthetic', 'lastName': 'Instructor',
                    'school': {'id': 7, 'nameEn': 'Synthetic verification school'},
                    'position': {'id': 1, 'nameEn': 'Lecturer'}, 'status': {'id': 1, 'nameEn': 'Working'}}
        program = {'id': 70, 'schoolId': 7, 'programNameEn': 'Synthetic program', 'code': '6B06101', 'status': True}
        discipline = {'subject': {'id': 501, 'nameEn': 'Synthetic discipline'}, 'school': {'id': 7},
                      'credits': 5, 'lessonTypes': [{'teacher': {'id': 1001, 'fullName': 'Synthetic Instructor'}}]}
        payloads = {'/api/v1/schools': {'items': [school]},
                    '/api/v1/education_programs': {'items': [program]},
                    '/api/v1/user/employees': {'data': [employee], 'page': 0, 'totalPages': 1, 'totalElements': 1},
                    '/api/v1/teacher_disciplines': {'items': [discipline], 'page': 0, 'totalPages': 1, 'totalElements': 1}}
        payload = payloads.get(path)
        self.send_response(200 if payload is not None else 404)
        self.send_header('Content-Type', 'application/json')
        self.end_headers()
        self.wfile.write(json.dumps(payload or {}).encode())

    def log_message(self, *_):
        pass

HTTPServer(('0.0.0.0', 8090), Handler).serve_forever()
