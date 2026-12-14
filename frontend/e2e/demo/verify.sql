-- Read-only reconciliation of active synthetic records in the local opencrm database.
BEGIN READ ONLY;
WITH accounts AS (
  SELECT id, uuid FROM crm.organizations WHERE NOT is_deleted AND name LIKE 'DEMO-Account-%'
), deals AS (
  SELECT id, uuid, organization_id FROM crm.deals WHERE NOT is_deleted AND name LIKE 'DEMO-Opportunity-%'
), books AS (
  SELECT id FROM pricing.price_books WHERE NOT is_deleted AND NOT is_default AND region LIKE 'DEMO-%'
), bundles AS (
  SELECT id FROM product.product_bundles WHERE NOT is_deleted AND name LIKE 'DEMO Suite %'
), quotes AS (
  SELECT q.id, q.status, q.approval_state
  FROM quote.quotes q JOIN deals d ON q.deal_external_id = d.uuid::text
  JOIN accounts a ON q.customer_external_id = a.uuid::text AND a.id = d.organization_id
  WHERE NOT q.is_deleted AND q.notes = 'Synthetic CRM/CPQ workflow sample'
), counts(entity, observed, expected) AS (
  SELECT 'accounts', count(*), 50 FROM accounts
  UNION ALL SELECT 'contacts', count(*), 150 FROM crm.contacts WHERE NOT is_deleted AND last_name LIKE 'DEMO-Contact-%'
  UNION ALL SELECT 'leads', count(*), 100 FROM crm.leads WHERE NOT is_deleted AND title LIKE 'DEMO-Lead-%'
  UNION ALL SELECT 'opportunities', count(*), 75 FROM deals
  UNION ALL SELECT 'linked activities', count(*), 200 FROM crm.activities t
    JOIN crm.contacts c ON c.id = t.contact_id AND c.organization_id = t.organization_id
    JOIN deals d ON d.id = t.deal_id AND d.organization_id = t.organization_id
    WHERE NOT t.is_deleted AND t.subject ~ '^DEMO-(Follow-up|Discovery)-'
  UNION ALL SELECT 'active products', count(*), 60 FROM product.products WHERE NOT is_deleted AND sku LIKE 'DEMO-SKU-%' AND status = 'ACTIVE'
  UNION ALL SELECT 'bundles', count(*), 10 FROM bundles
  UNION ALL SELECT 'bundle items', count(*), 30 FROM product.product_bundle_items WHERE NOT is_deleted AND bundle_id IN (SELECT id FROM bundles)
  UNION ALL SELECT 'nondefault price books', count(*), 5 FROM books
  UNION ALL SELECT 'price entries', count(*), 360 FROM pricing.price_book_entries WHERE NOT is_deleted AND price_book_id IN (SELECT id FROM books)
  UNION ALL SELECT 'pricing customers', count(*), 30 FROM pricing.customers WHERE NOT is_deleted AND external_id IN (SELECT uuid::text FROM accounts)
  UNION ALL SELECT 'rule sets', count(*), 10 FROM pricing.rule_sets WHERE NOT is_deleted AND description = 'Synthetic draft for pricing UAT'
  UNION ALL SELECT 'linked quotes', count(*), 60 FROM quotes
  UNION ALL SELECT 'quote lines', count(*), 180 FROM quote.quote_line_items WHERE NOT is_deleted AND quote_id IN (SELECT id FROM quotes)
  UNION ALL SELECT 'approval requests', count(*), 48 FROM approval.approval_requests WHERE NOT is_deleted AND quote_id IN (SELECT id::text FROM quotes)
)
SELECT *, observed = expected AS matches FROM counts;
SELECT status, approval_state, count(*) FROM quote.quotes
WHERE NOT is_deleted AND notes = 'Synthetic CRM/CPQ workflow sample'
GROUP BY status, approval_state ORDER BY status, approval_state;
COMMIT;
