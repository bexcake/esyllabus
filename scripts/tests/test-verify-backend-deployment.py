"""Deployment gates must reject old images and incomplete security rollouts."""
import importlib.util
import io
import json
from email.message import Message
from pathlib import Path
import unittest
import urllib.error
import urllib.response
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('deployment_check', Path(__file__).parents[1] / 'verify-backend-deployment.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class DeploymentVerificationTests(unittest.TestCase):
    def run_check(self, fault=None):
        def response(request, timeout):
            path = request.full_url.removeprefix('http://test-backend')
            headers = Message()
            headers['Content-Security-Policy'] = "object-src 'none'" if fault != 'missing-csp' else ''
            headers['Strict-Transport-Security'] = 'max-age=31536000'
            headers['X-Frame-Options'] = 'SAMEORIGIN'
            headers['X-Content-Type-Options'] = 'nosniff'
            headers['Referrer-Policy'] = 'no-referrer'
            status = 200
            if path == '/actuator/health': body = {'status': 'DOWN' if fault == 'unhealthy' else 'UP'}
            elif path == '/actuator/info': body = {'app': {'version': 'old' if fault == 'old-image' else 'a' * 40}}
            elif path == '/api/public/health': body = {'status': 'ok'}
            elif path == '/api/courses':
                status = 401
                invalid = request.has_header('Authorization')
                body = {'code': 'INVALID_TOKEN' if invalid else 'AUTH_REQUIRED', 'message': 'Authentication failed' if invalid else 'Authentication is required'}
                if fault == 'internal-error-disclosure': body['message'] = 'Internal identity provider failed'
            else:
                body = {'paths': {} if fault == 'missing-feature' else {'/api/syllabus-section-policies': {}, '/api/schools/{schoolId}/syllabus-sections': {'put': {}}}}
            raw = io.BytesIO(json.dumps(body).encode())
            if status == 401: raise urllib.error.HTTPError(request.full_url, status, 'Unauthorized', headers, raw)
            return urllib.response.addinfourl(raw, headers, request.full_url, status)
        with patch('urllib.request.urlopen', side_effect=response):
            module.verify('http://test-backend', 'a' * 40)

    def test_accepts_complete_rollout(self): self.run_check()

    def test_rejects_old_image(self):
        with self.assertRaisesRegex(RuntimeError, 'revision'): self.run_check('old-image')

    def test_rejects_disclosing_authentication_errors(self):
        with self.assertRaisesRegex(RuntimeError, 'Authentication error'): self.run_check('internal-error-disclosure')

    def test_rejects_missing_security_headers(self):
        with self.assertRaisesRegex(RuntimeError, 'CSP'): self.run_check('missing-csp')

    def test_rejects_missing_feature(self):
        with self.assertRaisesRegex(RuntimeError, 'Section policy'): self.run_check('missing-feature')

    def test_rejects_unhealthy_application(self):
        with self.assertRaisesRegex(RuntimeError, 'healthy'): self.run_check('unhealthy')


if __name__ == '__main__': unittest.main()
