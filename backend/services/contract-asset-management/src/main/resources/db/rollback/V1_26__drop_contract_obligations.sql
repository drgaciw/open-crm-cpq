-- Manual rollback of V1_26 (DRG-463). Destroys recorded obligations.
DROP TABLE IF EXISTS contract_obligations;
