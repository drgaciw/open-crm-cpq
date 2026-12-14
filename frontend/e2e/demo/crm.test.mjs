import assert from 'node:assert/strict';
import { test } from 'node:test';
import { seedCrm } from './crm.mjs';

test('CRM fixtures page through the gateway, resume without the manifest and keep account links', async () => {
  const unrelated = { id: 1, name: 'Existing account' };
  const records = { organizations: [unrelated], contacts: [], leads: [], deals: [], activities: [] };
  let nextId = 2;
  const api = {
    async get(path) {
      const { pathname, searchParams } = new URL(path, 'http://localhost');
      const collection = pathname.split('/').pop();
      let rows = records[collection];
      if (collection === 'activities') {
        const organizationId = Number(searchParams.get('organizationId'));
        assert.ok(organizationId > 1);
        rows = rows.filter((row) => row.organizationId === organizationId);
      }
      const size = Number(searchParams.get('size'));
      const offset = Number(searchParams.get('page')) * size;
      return rows.slice(offset, offset + size);
    },
    async post(path, body) {
      const id = nextId++;
      const row = { id, uuid: 'uuid-' + id, ...body };
      records[path.split('/').pop()].push(row);
      return row;
    },
  };

  const manifest = { crm: {} };
  await seedCrm({ api, manifest, save() {} });
  const { accounts, contacts, leads, opportunities, activities } = manifest.crm;
  assert.deepEqual([accounts, contacts, leads, opportunities, activities].map((rows) => rows.length), [50, 150, 100, 75, 200]);
  assert.ok(Object.values(manifest.crm).flat().every((row) => row.id && row.uuid && row.name.startsWith('DEMO-')));
  for (const row of [...records.deals, ...records.leads, ...records.activities]) {
    const person = records.contacts.find((c) => c.id === (row.primaryContactId ?? row.contactId));
    assert.equal(person.organizationId, row.organizationId);
  }
  const recovered = { crm: {} };
  await seedCrm({ api, manifest: recovered, save() {} });
  assert.deepEqual(recovered, manifest);
  assert.equal(nextId, 577);
  assert.deepEqual(unrelated, { id: 1, name: 'Existing account' });
});
