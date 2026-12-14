-- Only on the disposable database created by scale.mjs. Never truncate an existing schema.
BEGIN;
-- Trigger functions resolve unqualified account references through the service's schema.
SET LOCAL search_path TO crm, public;
DO $$
BEGIN
  IF current_database() <> 'quality_scale' OR EXISTS (SELECT 1 FROM crm.organizations)
     OR EXISTS (SELECT 1 FROM quote.quotes) OR EXISTS (SELECT 1 FROM product.products) THEN
    RAISE EXCEPTION 'Expected a fresh scale database';
  END IF;
END $$;

INSERT INTO crm.organizations(uuid,name,industry)
SELECT md5('account'||n)::uuid, 'Scale account '||n, 'Sector '||(n%20) FROM generate_series(1,:accounts) n;
INSERT INTO crm.contacts(uuid,first_name,last_name,email,organization_id)
SELECT md5('contact'||n)::uuid, 'Scale', 'Contact '||n, n||'@example.invalid', 1+(n-1)%:accounts
FROM generate_series(1,:contacts) n;
INSERT INTO crm.leads(uuid,title,organization_id,contact_id)
SELECT md5('lead'||n)::uuid, 'Scale lead '||n, 1+(n-1)%:accounts, 1+(n-1)%:contacts
FROM generate_series(1,:leads) n;
INSERT INTO crm.deals(uuid,name,amount,organization_id,primary_contact_id)
SELECT md5('deal'||n)::uuid, 'Scale deal '||n, n*10, 1+(n-1)%:accounts, 1+(n-1)%:contacts
FROM generate_series(1,:deals) n;
INSERT INTO product.products(uuid,name,sku,product_type,category,list_price)
SELECT md5('product'||n)::uuid, 'Scale product '||n, 'SCALE-'||n, 'SAAS_FLAT_RATE', 'SUBSCRIPTION', 25
FROM generate_series(1,:products) n;
INSERT INTO quote.quotes(uuid,quote_number,name,customer_external_id,deal_external_id,total_amount)
SELECT md5('quote'||n)::uuid, 'Q-SCALE-'||n, 'Scale quote '||n,
  md5('account'||(1+(n-1)%:accounts))::uuid, md5('deal'||(1+(n-1)%:deals))::uuid, 25*(:lines/:quotes)
FROM generate_series(1,:quotes) n;
INSERT INTO quote.quote_line_items(uuid,quote_id,product_external_id,line_number,quantity,list_price,net_price,extended_amount)
SELECT md5('line'||n)::uuid, 1+(n-1)/(:lines/:quotes), 'SCALE-'||(1+(n-1)%:products),
  1+(n-1)%(:lines/:quotes), 1,25,25,25 FROM generate_series(1,:lines) n;
COMMIT;
ANALYZE;
SELECT (SELECT count(*) FROM crm.organizations), (SELECT count(*) FROM crm.contacts),
  (SELECT count(*) FROM crm.leads), (SELECT count(*) FROM crm.deals), (SELECT count(*) FROM product.products),
  (SELECT count(*) FROM quote.quotes), (SELECT count(*) FROM quote.quote_line_items);
