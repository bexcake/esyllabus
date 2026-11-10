#!/usr/bin/env python3
"""Read-only checks for a newly deployed backend; never uses a real user's JWT."""
import json
import sys
import urllib.error
import urllib.request


def verify(base_url, revision):
    def request(path, headers=None):
        req = urllib.request.Request(base_url.rstrip('/') + path, headers=headers or {})
        try:
            response = urllib.request.urlopen(req, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            return response.code, response.headers, json.load(response)

    def require(condition, message):
        if not condition:
            raise RuntimeError(message)

    status, headers, body = request('/actuator/health')
    require(status == 200 and body.get('status') == 'UP', 'Backend is not healthy')
    status, headers, body = request('/actuator/info')
    require(status == 200 and body.get('app', {}).get('version') == revision, 'Running revision differs from the deployed commit')
    status, headers, body = request('/api/public/health', {'X-Forwarded-Proto': 'https'})
    require(status == 200 and body.get('status') == 'ok', 'Public health endpoint failed')
    require(headers.get('Strict-Transport-Security') == 'max-age=31536000', 'HTTPS HSTS header is missing')
    for auth, code, message in [(None, 'AUTH_REQUIRED', 'Authentication is required'), ('Bearer invalid', 'INVALID_TOKEN', 'Authentication failed')]:
        status, headers, body = request('/api/courses', {'Authorization': auth} if auth else {})
        require(status == 401 and body.get('code') == code and body.get('message') == message, 'Authentication error response differs from the new contract')
        require("object-src 'none'" in headers.get('Content-Security-Policy', ''), 'CSP header is missing')
        require(headers.get('X-Frame-Options') == 'SAMEORIGIN', 'Frame protection is missing')
        require(headers.get('X-Content-Type-Options') == 'nosniff', 'Content type protection is missing')
        require(headers.get('Referrer-Policy') == 'no-referrer', 'Referrer policy is missing')
    status, headers, body = request('/v3/api-docs')
    paths = body.get('paths', {})
    require(status == 200 and '/api/syllabus-section-policies' in paths, 'Section policy endpoints are not deployed')
    require('put' in paths.get('/api/schools/{schoolId}/syllabus-sections', {}), 'Section policy update endpoint is missing')
    print('BACKEND_VERIFIED revision=' + revision + ' health=UP authentication=protected security_headers=present section_policy_api=present')


if __name__ == '__main__':
    try:
        verify(sys.argv[1], sys.argv[2])
    except Exception as error:
        print('DEPLOYMENT_CHECK_FAILED: ' + str(error), file=sys.stderr)
        sys.exit(1)
