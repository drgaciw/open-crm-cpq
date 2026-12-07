-- Manual rollback of V1_29 (DRG-462 / BC-07-05). Destroys renewal_opportunities and removes V1_29 history.
DROP TABLE IF EXISTS renewal_opportunities;
DELETE FROM flyway_schema_history WHERE version = '1.29';
