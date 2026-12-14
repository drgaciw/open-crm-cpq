/** Rebuild the manifest from active gateway records, even after an interrupted write. */
export async function seedCrm({ api, manifest, save }) {
  const crm = manifest.crm;
  const size = 50;
  const day = (offset) => new Date(Date.now() + offset * 86_400_000).toISOString();

  async function seedCollection(key, path, field, count, make) {
    // createApi unwraps the envelope, including its pagination metadata. Activities
    // have no global collection, so enumerate just the seeded accounts' timelines.
    const existing = new Map();
    const filters = key === 'activities' ? crm.accounts.map(({ id }) => '&organizationId=' + id) : [''];
    for (const filter of filters) {
      for (let page = 0; ; page++) {
        const rows = await api.get(`${path}?page=${page}&size=${size}&sort=id,asc${filter}`);
        if (!Array.isArray(rows)) throw new Error(`Unexpected ${key} list response`);
        for (const row of rows) {
          if (row[field]?.startsWith('DEMO-')) existing.set(row[field], row);
        }
        if (rows.length < size) break;
      }
    }
    crm[key] = [];
    for (let i = 0; i < count; i++) {
      const payload = make(i, String(i + 1).padStart(3, '0'));
      const name = payload[field];
      const row = existing.get(name) ?? await api.post(path, payload);
      if (!row?.id || !row.uuid || row[field] !== name || row.organizationId !== payload.organizationId) {
        throw new Error(`Unexpected CRM record or account link for ${name}`);
      }
      const { id, uuid, organizationId } = row;
      crm[key].push(organizationId == null ? { id, uuid, name } : { id, uuid, name, organizationId });
    }
    save();
  }

  const industries = ['Technology', 'Manufacturing', 'Education', 'Healthcare', 'Retail'];
  const cities = ['Austin', 'Denver', 'Seattle', 'Chicago', 'Boston'];
  await seedCollection('accounts', '/api/v1/organizations', 'name', 50, (i, n) => ({
    name: `DEMO-Account-${n}`,
    industry: industries[i % industries.length],
    city: cities[i % cities.length],
    country: 'US',
    employeeCount: 20 + i * 35,
    annualRevenue: 500000 + i * 250000,
  }));

  const accountId = (i) => crm.accounts[i % crm.accounts.length].id;
  await seedCollection('contacts', '/api/v1/contacts', 'lastName', 150, (i, n) => ({
    firstName: ['Avery', 'Robin', 'Morgan'][Math.floor(i / crm.accounts.length)],
    lastName: `DEMO-Contact-${n}`,
    email: `demo-contact-${n}@example.com`,
    jobTitle: ['Director', 'Buyer', 'Analyst'][Math.floor(i / crm.accounts.length)],
    primary: i < crm.accounts.length,
    organizationId: accountId(i),
  }));

  await seedCollection('leads', '/api/v1/leads', 'title', 100, (i, n) => ({
    title: `DEMO-Lead-${n}`,
    source: ['Web', 'Referral', 'Conference'][i % 3],
    priority: ['LOW', 'MEDIUM', 'HIGH', 'URGENT'][i % 4],
    estimatedValue: 1250 + i * 250,
    organizationId: accountId(i),
    contactId: crm.contacts[i].id,
  }));

  await seedCollection('opportunities', '/api/v1/deals', 'name', 75, (i, n) => ({
    name: `DEMO-Opportunity-${n}`,
    organizationId: accountId(i),
    primaryContactId: crm.contacts[i % crm.accounts.length].id,
    amount: 5000 + i * 1000,
    currency: 'USD',
    termMonths: [12, 24, 36][i % 3],
    expectedCloseDate: day(i + 7).slice(0, 10),
  }));

  await seedCollection('activities', '/api/v1/activities', 'subject', 200, (i, n) => {
    const task = Math.floor(i / crm.accounts.length) % 2 === 1;
    return {
      subject: `DEMO-${task ? 'Follow-up' : 'Discovery'}-${n}`,
      type: task ? 'TASK' : 'NOTE',
      body: task ? 'Send pricing options to buyer.' : 'Reviewed subscription seats and renewal terms.',
      ...(task && { dueAt: day(i % 14 + 1) }),
      organizationId: accountId(i),
      contactId: crm.contacts[i % crm.contacts.length].id,
      dealId: crm.opportunities[i % crm.accounts.length].id,
    };
  });
}
