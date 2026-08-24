-- Durable command journal for payment creation and maker/checker decisions.
CREATE TABLE payment_operation (
  id uuid PRIMARY KEY,
  tenant_id uuid NOT NULL REFERENCES tenant_registry(id),
  command_kind varchar(16) NOT NULL CHECK (command_kind IN ('CREATE','DECIDE')),
  operation_key varchar(260) NOT NULL,
  payload_hash char(64) NOT NULL,
  payment_id uuid NOT NULL,
  phase varchar(16) NOT NULL CHECK (phase IN ('RECEIVED','VALIDATED','AUDITED','PUBLISHED')),
  outcome varchar(16) CHECK (outcome IS NULL OR outcome IN ('APPLIED','DECLINED','CONFLICTED')),
  owner_token uuid,
  lease_until timestamptz,
  fence bigint NOT NULL DEFAULT 0 CHECK (fence >= 0),
  required_approvals integer,
  published_payment_version bigint,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (tenant_id, command_kind, operation_key),
  UNIQUE (tenant_id, id)
);

ALTER TABLE payment_instruction ADD COLUMN creation_operation_id uuid;
ALTER TABLE approval_record ADD COLUMN operation_id uuid;
ALTER TABLE compliance_audit ADD COLUMN operation_id uuid;

ALTER TABLE payment_instruction
  ADD CONSTRAINT payment_instruction_creation_operation_fk
  FOREIGN KEY (tenant_id, creation_operation_id) REFERENCES payment_operation(tenant_id, id);
ALTER TABLE approval_record
  ADD CONSTRAINT approval_record_operation_fk
  FOREIGN KEY (tenant_id, operation_id) REFERENCES payment_operation(tenant_id, id);
ALTER TABLE compliance_audit
  ADD CONSTRAINT compliance_audit_operation_fk
  FOREIGN KEY (tenant_id, operation_id) REFERENCES payment_operation(tenant_id, id);

CREATE TABLE reservation_ledger (
  id uuid PRIMARY KEY,
  tenant_id uuid NOT NULL REFERENCES tenant_registry(id),
  operation_id uuid NOT NULL,
  payment_id uuid NOT NULL,
  account_id uuid NOT NULL,
  effect varchar(12) NOT NULL CHECK (effect IN ('RESERVE','RELEASE')),
  amount numeric(19,2) NOT NULL CHECK (amount > 0),
  currency char(3) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  FOREIGN KEY (tenant_id, operation_id) REFERENCES payment_operation(tenant_id, id),
  FOREIGN KEY (tenant_id, payment_id) REFERENCES payment_instruction(tenant_id, id),
  FOREIGN KEY (tenant_id, account_id) REFERENCES cash_account(tenant_id, id)
);

CREATE INDEX payment_operation_tenant_phase_idx ON payment_operation(tenant_id, phase, updated_at);
CREATE INDEX reservation_ledger_tenant_payment_idx ON reservation_ledger(tenant_id, payment_id, created_at);

ALTER TABLE payment_operation ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_operation FORCE ROW LEVEL SECURITY;
CREATE POLICY payment_operation_tenant_policy ON payment_operation FOR ALL TO treasury_app
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

ALTER TABLE reservation_ledger ENABLE ROW LEVEL SECURITY;
ALTER TABLE reservation_ledger FORCE ROW LEVEL SECURITY;
CREATE POLICY reservation_ledger_tenant_policy ON reservation_ledger FOR ALL TO treasury_app
  USING (tenant_id = app_current_tenant()) WITH CHECK (tenant_id = app_current_tenant());

GRANT SELECT, INSERT, UPDATE, DELETE ON payment_operation, reservation_ledger TO treasury_app;
