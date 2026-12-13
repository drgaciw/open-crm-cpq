# authorization-service

Own role assignments and permission grants. Resource policies remain with the owning domains.

Candidate roots and process managers include **Role, RoleAssignment, Permission**.

## Validation evidence

| Dimension | Rule | Status | Evidence |
|---|---|---|---|
| boundaries | Writes fail closed on missing authority | passed | [AuthorizationWriteGuardFailClosedTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/security/AuthorizationWriteGuardFailClosedTest.java), [AuthorizationWriteGuardUserTokenTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/security/AuthorizationWriteGuardUserTokenTest.java) |
| aggregates | Duplicate role assignment is idempotent | passed | [RoleAssignmentServiceTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/service/RoleAssignmentServiceTest.java) |
| invariants | Grants and queries use the owner policy | passed | [PermissionGrantServiceTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/service/PermissionGrantServiceTest.java), [AuthorizationQueryServiceTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/service/AuthorizationQueryServiceTest.java) |
| events | Role assignment emits the registered event | passed | [RoleAssignmentServiceTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/service/RoleAssignmentServiceTest.java), [common/EventContractFitnessTest](../../../backend/libs/common/src/test/java/com/opencrm/common/event/EventContractFitnessTest.java) |
| direction | The authorization boundary maps requests through its registered mapper | passed | [RoleAssignmentMapperRegistrationTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/mapper/RoleAssignmentMapperRegistrationTest.java) |
| language | Internal permission representations match the compiled contract | passed | [FrontendContractTest](../../../backend/services/authorization-service/src/test/java/com/opencrm/authorization/FrontendContractTest.java) |
| regression | Concurrent grants are proven under real database contention | unverified | [DDD-05](../exceptions.md#ddd-05) |

## Dependencies

- **HTTP providers** — None recorded
- **Declared Kafka inputs** — None recorded
- **Reactor libraries** — common, security

[Scorecard](../compliance-scorecard.md) · [Model inventory](../aggregate-catalog.json)
