// 게이트웨이(AuthorizationHeaderFilter)가 검증하는 것과 같은 HS256 JWT를 테스트용 비밀키로 직접 서명한다.
// jjwt의 signWith(HS256, String)은 문자열을 Base64로 디코딩한 바이트를 키로 쓰므로 여기서도 디코딩해서 쓴다.
import crypto from 'k6/crypto';
import encoding from 'k6/encoding';

const b64url = (s) => encoding.b64encode(s, 'rawurl');

export function makeToken(secretBase64, userId, role) {
  const header = b64url(JSON.stringify({ alg: 'HS256', typ: 'JWT' }));
  const now = Math.floor(Date.now() / 1000);
  const payload = b64url(JSON.stringify({ sub: String(userId), auth: role, iat: now, exp: now + 3600 }));
  const key = encoding.b64decode(secretBase64, 'std');
  const signature = crypto.hmac('sha256', key, `${header}.${payload}`, 'base64rawurl');
  return `${header}.${payload}.${signature}`;
}
