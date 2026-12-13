/** Ephemeral OIDC fixture. Keys, codes, and identities are private to this loopback test. */
import { createServer } from 'node:https';
import { readFileSync } from 'node:fs';
import { generateKeyPairSync, randomUUID, createHash, sign } from 'node:crypto';
import assert from 'node:assert/strict';

const { UAT_BASE_URL, TEST_TENANT, TEST_ISSUER, TEST_TLS, TEST_SECRET } = process.env;
assert.equal(process.env.UAT_ISOLATED, '1');
assert.equal(UAT_BASE_URL, 'http://127.0.0.1:14231');
assert.equal(TEST_ISSUER, 'https://127.0.0.1:28099/' + TEST_TENANT + '/v2.0');
assert.ok(TEST_SECRET);
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: 'fixture', alg: 'RS256', use: 'sig' };
const roles = {
  seller: ['CPQ.User'],
  admin: ['Admin'],
  reviewer: ['CFO', 'InstalledBase.Read'],
};
const actors = { admin: randomUUID(), seller: randomUUID(), reviewer: randomUUID() };
const encode = (value) => Buffer.from(JSON.stringify(value)).toString('base64url');
function token(claims) {
  const iat = Math.floor(Date.now() / 1000);
  const body =
    encode({ alg: 'RS256', kid: jwk.kid, typ: 'JWT' }) +
    '.' +
    encode({ iss: TEST_ISSUER, iat, exp: iat + 900, tid: TEST_TENANT, aud: 'api://opencrm-api', ...claims });
  return body + '.' + sign('RSA-SHA256', Buffer.from(body), privateKey).toString('base64url');
}
const codes = new Map();
const callback = UAT_BASE_URL + '/login/oauth2/code/entra';
const server = createServer(
  { key: readFileSync(TEST_TLS + '/key.pem'), cert: readFileSync(TEST_TLS + '/cert.pem') },
  async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    const json = (data) => {
      res.setHeader('Content-Type', 'application/json');
      res.end(JSON.stringify(data));
    };
    const url = new URL(req.url, TEST_ISSUER);
    const path = '/' + TEST_TENANT;
    try {
      if (url.pathname === path + '/discovery/v2.0/keys') return json({ keys: [jwk] });
      if (url.pathname === path + '/oauth2/v2.0/authorize') {
        const q = Object.fromEntries(url.searchParams);
        assert.equal(q.client_id, 'uat-gateway');
        assert.equal(q.redirect_uri, callback);
        assert.equal(q.code_challenge_method, 'S256');
        assert.ok(q.state && q.nonce && q.code_challenge);
        if (!q.role) {
          res.setHeader('Content-Type', 'text/html');
          return res.end(
            '<h1>Test identities</h1>' +
              Object.keys(roles)
                .map((role) => '<a href="?' + new URLSearchParams({ ...q, role }).toString() + '">' + role + '</a>')
                .join(' '),
          );
        }
        assert.ok(Object.hasOwn(roles, q.role));
        const code = randomUUID();
        codes.set(code, { ...q, expires: Date.now() + 60_000 });
        res.writeHead(302, { Location: callback + '?' + new URLSearchParams({ code, state: q.state }) });
        return res.end();
      }
      assert.equal(url.pathname, path + '/oauth2/v2.0/token');
      let data = '';
      for await (const chunk of req) data += chunk;
      const p = Object.fromEntries(new URLSearchParams(data));
      assert.equal(p.client_secret, TEST_SECRET);
      const base = { expires_in: 900, token_type: 'Bearer' };
      if (p.grant_type === 'client_credentials') {
        assert.ok(
          [
            'quote-service',
            'pricing-service',
            'configuration-engine',
            'approval-routing',
            'pricebook-service',
            'product-service',
            'contract-asset-management',
          ].includes(p.client_id),
        );
        return json({
          ...base,
          access_token: token({ sub: p.client_id, azp: p.client_id, idtyp: 'app', roles: ['Internal.Invoke'] }),
        });
      }
      assert.equal(p.grant_type, 'authorization_code');
      assert.equal(p.client_id, 'uat-gateway');
      assert.equal(p.redirect_uri, callback);
      const request = codes.get(p.code);
      codes.delete(p.code);
      assert.ok(request?.expires > Date.now());
      assert.equal(createHash('sha256').update(p.code_verifier).digest('base64url'), request.code_challenge);
      const person = {
        sub: actors[request.role],
        oid: actors[request.role],
        account_id: 'UAT-AUTH',
        roles: roles[request.role],
      };
      return json({
        ...base,
        scope: request.scope,
        id_token: token({ ...person, aud: p.client_id, nonce: request.nonce }),
        access_token: token({ ...person, scp: 'access_as_user', azp: p.client_id }),
      });
    } catch (error) {
      console.error(
        'Test identity request rejected',
        url.pathname,
        error.stack.split('\n').find((line) => line.includes('auth-provider.mjs')),
      );
      res.writeHead(400);
      res.end();
    }
  },
);
server.listen(28099, '127.0.0.1');
