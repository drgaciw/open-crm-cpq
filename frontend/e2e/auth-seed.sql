-- Disposable, independently created database. A foreign row must never appear under the fixture tenant.
WITH seeded AS (
    INSERT INTO contract.subscriptions (id, uuid, subscription_number, customer_id, quote_id, status, plan_name,
                                         start_date, end_date, tenant_id)
    VALUES
      (90001, gen_random_uuid(), 'UAT-AUTH-1', 'UAT-AUTH', 'UAT-Q-1', 'ACTIVE', 'UAT-Plan-One', CURRENT_DATE, CURRENT_DATE+365, '00000000-0000-4000-8000-000000000001'),
      (90002, gen_random_uuid(), 'UAT-AUTH-2', 'UAT-AUTH', 'UAT-Q-2', 'ACTIVE', 'UAT-Plan-Two', CURRENT_DATE, CURRENT_DATE+365, '00000000-0000-4000-8000-000000000002')
    RETURNING id, subscription_number
)
INSERT INTO contract.assets (id, uuid, account_id, contract_line_id, subscription_id, product_ref, quantity, status, effective_start, effective_end)
SELECT id, gen_random_uuid(), 'UAT-AUTH', gen_random_uuid(), id, 'SKU-' || subscription_number, 1, 'ACTIVE', CURRENT_DATE, CURRENT_DATE+365 FROM seeded;
