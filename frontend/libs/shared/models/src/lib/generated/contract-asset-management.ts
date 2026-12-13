// Generated from contract-asset-management.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/amendments/{amendmentId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AmendmentController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}/revisions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_open"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:accept": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_accept"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:execute": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_execute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:record-approval": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:send-for-signature": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_sendForSignature"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:submit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendments/{amendmentId}:withdraw": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentController_withdraw"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetController_list"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets/reports/churn": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetReportController_churn"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets/reports/upcoming-renewals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetReportController_upcomingRenewals"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets/{assetId}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetQueryController_history"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets/{assetId}/supersede-chain": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetQueryController_supersedeChain"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/assets/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AssetController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/history-backfill/apply": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentHistoryBackfillController_apply"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/history-backfill/compensate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentHistoryBackfillController_compensate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/history-backfill/dry-run": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AmendmentHistoryBackfillController_dryRun"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/migration-phases/coexistence/{subscriptionId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MigrationPhaseManifestController_checkCoexistence"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/migration-phases/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MigrationPhaseManifestController_preview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/admin/migration-phases/validate-expansion": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MigrationPhaseManifestController_validateExpansion"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/amendments/{amendmentId}:apply": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentAdminApplyController_apply"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/commitments/close": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommitmentController_close"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/commitments/settlements/{agreement}/{start}/{revision}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommitmentController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/coterm/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CoTermController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/fulfilment-decomposition/decompose": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FulfillmentDecompositionController_decompose"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/fulfilment-decomposition/documents/{documentId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FulfillmentDecompositionController_listByDocument"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/licence-surrenders/schedule": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PerpetualLicenceSurrenderController_schedule"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/licence-surrenders/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PerpetualLicenceSurrenderController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/licence-surrenders/{id}/confirm-revocation": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PerpetualLicenceSurrenderController_confirmRevocation"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/lifecycle-dry-run/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LifecycleDryRunController_preview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/lifecycle-dry-run/reversibility/{documentId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LifecycleDryRunController_checkReversibility"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/meters": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["UsageIngestionController_listMeters"];
        put?: never;
        post: operations["UsageIngestionController_createMeter"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/one-time-charges/validate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["OneTimeChargeController_validate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/renewal-candidates": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RenewalOpportunityController_getRenewalCandidates"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/restructure/plan": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RestructurePlanController_plan"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/true-up-a4/assessments/{assessmentId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CapacityTrueUpA4Controller_getAssessment"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/true-up-a4/assessments/{assessmentId}/corrections": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CapacityTrueUpA4Controller_submitCorrection"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/true-up-a4/assessments/{assessmentId}/revisions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CapacityTrueUpA4Controller_listRevisions"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/true-up-a4/snapshots/{snapshotId}/assess": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CapacityTrueUpA4Controller_assessSnapshot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/disputes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MeterProvenanceController_openDispute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/readings/{usageRecordId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MeterProvenanceController_getReading"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/readings/{usageRecordId}/attest": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MeterProvenanceController_attestReading"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/readings/{usageRecordId}/correct": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MeterProvenanceController_correctReading"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/readings/{usageRecordId}/disputes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MeterProvenanceController_listDisputes"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/snapshots": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MeterProvenanceController_createSnapshot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/snapshots/{snapshotId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MeterProvenanceController_getSnapshot"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-provenance/snapshots/{snapshotId}/freeze": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MeterProvenanceController_freezeSnapshot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/rate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["UsageRatingController_ratePeriod"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/rated/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["UsageRatingController_getRatedPeriod"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/summary": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["UsageRatingController_getSummary"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/true-up": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["UsageRatingController_evaluateTrueUp"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/true-up/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["UsageRatingController_previewTrueUp"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-rating/true-up/snapshots/{snapshotId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["UsageRatingController_assessSnapshot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/usage-records": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["UsageIngestionController_listUsageRecords"];
        put?: never;
        post: operations["UsageIngestionController_ingest"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/amendments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AmendmentController_listByContract"];
        put?: never;
        post: operations["AmendmentController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/license-lines": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PerpetualMaintenanceController_listLines"];
        put?: never;
        post: operations["PerpetualMaintenanceController_registerLine"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/license-lines/renewal-eligibility": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PerpetualMaintenanceController_evaluateRenewalEligibility"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/obligations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ObligationController_list"];
        put?: never;
        post: operations["ObligationController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/ownership": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContractVisibilityController_getOwnership"];
        put: operations["ContractVisibilityController_transferOwnership"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/precedence": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContractPrecedenceController_getPrecedence"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/precedence/transfer": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ContractPrecedenceController_transferPrecedence"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/renewal-opportunity": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RenewalOpportunityController_createRenewalOpportunity"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/renewal-settings": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RenewalAutomationSettingsController_getSettings"];
        put: operations["RenewalAutomationSettingsController_upsertSettings"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/renewal-settings/audit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RenewalAutomationSettingsController_getAudit"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/renewal-settings/kickoff-eligibility": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RenewalAutomationSettingsController_evaluateKickoffEligibility"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/visibility/audit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContractVisibilityController_readAudit"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contracts/{contractId}/visibility/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ContractVisibilityController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/lifecycle-changes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LifecycleWorkQueueController_listQueue"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/lifecycle-changes/{documentId}/assignment": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["LifecycleWorkQueueController_updateAssignment"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/obligations/{obligationId}:fulfil": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ObligationController_fulfil"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/signature-envelopes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SignatureEnvelopeController_sendForSignature"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/signature-envelopes/{envelopeId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SignatureEnvelopeController_getEnvelopeStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/signature-envelopes/{envelopeId}/void": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SignatureEnvelopeController_voidEnvelope"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/signature-envelopes/{envelopeId}/webhooks/stub-provider": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SignatureEnvelopeWebhookController_receiveStubProviderWebhook"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SubscriptionController_list"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/by-number/{number}/ramp-schedule": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RampScheduleController_byNumber"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/customer/{customerId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SubscriptionController_getByCustomer"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/status/{status}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SubscriptionController_getByStatus"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SubscriptionController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}/activate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SubscriptionController_activate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SubscriptionController_cancel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}/ramp-schedule": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RampScheduleController_byId"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}/renew": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SubscriptionController_renew"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/subscriptions/{id}/suspend": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SubscriptionController_suspend"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AmendmentControllerApprovalBody: {
            approvalRef?: string | null;
            /** Format: int32 */
            version?: number;
        };
        AmendmentHistoryBackfillDtosApplyRequest: {
            dryRunConfirmed?: boolean | null;
        };
        AmendmentHistoryBackfillDtosApplyResult: {
            idempotentNoOp?: boolean;
            /** Format: int64 */
            insertedCount?: number;
            marker?: string | null;
        };
        AmendmentHistoryBackfillDtosCompensateResult: {
            marker?: string | null;
            /** Format: int64 */
            removedCount?: number;
        };
        AmendmentHistoryBackfillDtosDryRunResult: {
            /** Format: int64 */
            backfilledCandidates?: number;
            marker?: string | null;
            /** Format: int64 */
            originalCandidates?: number;
            /** Format: int64 */
            totalCandidates?: number;
            writesPerformed?: boolean;
        };
        AmendmentPageView: {
            content?: components["schemas"]["AmendmentSummaryView"][] | null;
            /** Format: int32 */
            page?: number;
            /** Format: int32 */
            size?: number;
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        AmendmentSummaryView: {
            /** Format: date */
            actionDate?: string | null;
            amendmentNumber?: string | null;
            /** Format: int32 */
            amendmentSeq?: number | null;
            arrDelta?: number | null;
            /** Format: date */
            contractEffectiveDate?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            currency?: string | null;
            /** @enum {string|null} */
            documentKind?: "ORIGINAL" | "AMENDMENT" | "RENEWAL" | "AMENDED_AND_RESTATED" | "TRUE_UP_NOTICE" | "TERMINATION" | "RESTRUCTURE" | "BACKFILLED" | null;
            /** Format: uuid */
            id?: string | null;
            provisionalNumber?: string | null;
            /** @enum {string|null} */
            signaturePolicy?: "WET" | "E_SIGN" | "CLICK_THROUGH" | "NOTICE_ONLY" | "NOT_REQUIRED" | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "IN_REVIEW" | "APPROVED" | "OUT_FOR_SIGNATURE" | "REJECTED" | "EXECUTED" | "WITHDRAWN" | "APPLIED" | "PARTIALLY_APPLIED" | "APPLY_BLOCKED" | "VOID" | null;
            tcvDelta?: number | null;
            /** Format: int32 */
            version?: number;
        };
        AmendmentView: {
            amendmentNumber?: string | null;
            /** Format: int32 */
            amendmentSeq?: number | null;
            approvalRef?: string | null;
            arrDelta?: number | null;
            contentDigest?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            creditTotal?: number | null;
            /** Format: uuid */
            id?: string | null;
            lines?: components["schemas"]["LineView"][] | null;
            oneTimeTotal?: number | null;
            provisionalNumber?: string | null;
            revisions?: components["schemas"]["RevisionView"][] | null;
            signatureEnvelopeRef?: string | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "IN_REVIEW" | "APPROVED" | "OUT_FOR_SIGNATURE" | "REJECTED" | "EXECUTED" | "WITHDRAWN" | "APPLIED" | "PARTIALLY_APPLIED" | "APPLY_BLOCKED" | "VOID" | null;
            tcvDelta?: number | null;
            /** Format: int32 */
            version?: number;
        };
        ApiResponseAmendmentHistoryBackfillDtosApplyResult: {
            data?: components["schemas"]["AmendmentHistoryBackfillDtosApplyResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentHistoryBackfillDtosCompensateResult: {
            data?: components["schemas"]["AmendmentHistoryBackfillDtosCompensateResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentHistoryBackfillDtosDryRunResult: {
            data?: components["schemas"]["AmendmentHistoryBackfillDtosDryRunResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentPageView: {
            data?: components["schemas"]["AmendmentPageView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentView: {
            data?: components["schemas"]["AmendmentView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAssetChurnReport: {
            data?: components["schemas"]["AssetChurnReport"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAssetDto: {
            data?: components["schemas"]["AssetDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCapacityTrueUpA4ModelsA4AssessmentRecord: {
            data?: components["schemas"]["CapacityTrueUpA4ModelsA4AssessmentRecord"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCapacityTrueUpAssessmentDto: {
            data?: components["schemas"]["CapacityTrueUpAssessmentDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCapacityTrueUpPreviewDto: {
            data?: components["schemas"]["CapacityTrueUpPreviewDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCoTermDtosCoTermEvaluationResponse: {
            data?: components["schemas"]["CoTermDtosCoTermEvaluationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractPrecedenceDtosContractPrecedenceStateDto: {
            data?: components["schemas"]["ContractPrecedenceDtosContractPrecedenceStateDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractPrecedenceDtosTransferPrecedenceResponse: {
            data?: components["schemas"]["ContractPrecedenceDtosTransferPrecedenceResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractVisibilityDtosAuditVisibilityResponse: {
            data?: components["schemas"]["ContractVisibilityDtosAuditVisibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractVisibilityDtosContractOwnershipDto: {
            data?: components["schemas"]["ContractVisibilityDtosContractOwnershipDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContractVisibilityDtosEvaluateVisibilityResponse: {
            data?: components["schemas"]["ContractVisibilityDtosEvaluateVisibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDocumentApplyControllerApplyView: {
            data?: components["schemas"]["DocumentApplyControllerApplyView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFulfillmentDecompositionDtosDecomposeFulfillmentResponse: {
            data?: components["schemas"]["FulfillmentDecompositionDtosDecomposeFulfillmentResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLicenceSurrenderDtosPerpetualLicenceSurrenderDto: {
            data?: components["schemas"]["LicenceSurrenderDtosPerpetualLicenceSurrenderDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLifecycleDryRunDtosDryRunPreviewResponse: {
            data?: components["schemas"]["LifecycleDryRunDtosDryRunPreviewResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLifecycleDryRunDtosReversibilityCheckResponse: {
            data?: components["schemas"]["LifecycleDryRunDtosReversibilityCheckResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLifecycleWorkQueueDtosQueueAssignmentResponse: {
            data?: components["schemas"]["LifecycleWorkQueueDtosQueueAssignmentResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLifecycleWorkQueueDtosWorkQueueListResponse: {
            data?: components["schemas"]["LifecycleWorkQueueDtosWorkQueueListResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAssetDto: {
            data?: components["schemas"]["AssetDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAssetHistoryEntryDto: {
            data?: components["schemas"]["AssetHistoryEntryDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListCapacityTrueUpA4ModelsA4AssessmentRecord: {
            data?: components["schemas"]["CapacityTrueUpA4ModelsA4AssessmentRecord"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListFulfillmentDecompositionDtosFulfillmentRequestView: {
            data?: components["schemas"]["FulfillmentDecompositionDtosFulfillmentRequestView"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListInstalledAssetDto: {
            data?: components["schemas"]["InstalledAssetDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListMeterDefinitionDto: {
            data?: components["schemas"]["MeterDefinitionDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListMeterProvenanceDtosMeterReadingDisputeDto: {
            data?: components["schemas"]["MeterProvenanceDtosMeterReadingDisputeDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListObligationDto: {
            data?: components["schemas"]["ObligationDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPerpetualMaintenanceDtosContractLineDto: {
            data?: components["schemas"]["PerpetualMaintenanceDtosContractLineDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRenewalAutomationSettingsDtosRenewalSettingsAuditDto: {
            data?: components["schemas"]["RenewalAutomationSettingsDtosRenewalSettingsAuditDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRenewalCandidateDto: {
            data?: components["schemas"]["RenewalCandidateDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListSubscriptionDto: {
            data?: components["schemas"]["SubscriptionDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListUsageRecordDto: {
            data?: components["schemas"]["UsageRecordDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMeterDefinitionDto: {
            data?: components["schemas"]["MeterDefinitionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMeterProvenanceDtosCorrectReadingResponse: {
            data?: components["schemas"]["MeterProvenanceDtosCorrectReadingResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMeterProvenanceDtosMeterReadingDisputeDto: {
            data?: components["schemas"]["MeterProvenanceDtosMeterReadingDisputeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMeterProvenanceDtosTrueUpMeterSnapshotDto: {
            data?: components["schemas"]["MeterProvenanceDtosTrueUpMeterSnapshotDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMeterProvenanceDtosUsageReadingProvenanceDto: {
            data?: components["schemas"]["MeterProvenanceDtosUsageReadingProvenanceDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMigrationPhaseDtosCoexistenceCheckResponse: {
            data?: components["schemas"]["MigrationPhaseDtosCoexistenceCheckResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMigrationPhaseDtosPhaseExpansionValidationResponse: {
            data?: components["schemas"]["MigrationPhaseDtosPhaseExpansionValidationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMigrationPhaseDtosPhaseManifestPreviewResponse: {
            data?: components["schemas"]["MigrationPhaseDtosPhaseManifestPreviewResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseObligationDto: {
            data?: components["schemas"]["ObligationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseOneTimeChargeDtosBillingChargeFieldContractDto: {
            data?: components["schemas"]["OneTimeChargeDtosBillingChargeFieldContractDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageInfo: {
            hasNext?: boolean;
            hasPrevious?: boolean;
            /** Format: int32 */
            page?: number;
            /** Format: int32 */
            size?: number;
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        ApiResponsePageSubscriptionDto: {
            data?: components["schemas"]["PageSubscriptionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePerpetualMaintenanceDtosContractLineDto: {
            data?: components["schemas"]["PerpetualMaintenanceDtosContractLineDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePerpetualMaintenanceDtosRenewalEligibilityResponse: {
            data?: components["schemas"]["PerpetualMaintenanceDtosRenewalEligibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRampScheduleDto: {
            data?: components["schemas"]["RampScheduleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRatedUsagePeriodDto: {
            data?: components["schemas"]["RatedUsagePeriodDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRenewalAutomationSettingsDtosKickoffEligibilityResponse: {
            data?: components["schemas"]["RenewalAutomationSettingsDtosKickoffEligibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRenewalAutomationSettingsDtosRenewalSettingsDto: {
            data?: components["schemas"]["RenewalAutomationSettingsDtosRenewalSettingsDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRenewalOpportunityDto: {
            data?: components["schemas"]["RenewalOpportunityDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRestructurePlanDtosRestructurePlanResponse: {
            data?: components["schemas"]["RestructurePlanDtosRestructurePlanResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSettlement: {
            data?: components["schemas"]["Settlement"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSignatureEnvelopeDto: {
            data?: components["schemas"]["SignatureEnvelopeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSubscriptionDto: {
            data?: components["schemas"]["SubscriptionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSupersedeChainDto: {
            data?: components["schemas"]["SupersedeChainDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseUpcomingRenewalsReport: {
            data?: components["schemas"]["UpcomingRenewalsReport"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseUsageRecordDto: {
            data?: components["schemas"]["UsageRecordDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseUsageSummaryDto: {
            data?: components["schemas"]["UsageSummaryDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseVerifiedTrueUpServiceAssessment: {
            data?: components["schemas"]["VerifiedTrueUpServiceAssessment"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseVoid: {
            data?: Record<string, never>;
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        AssetChurnEventDto: {
            accountId?: string | null;
            assetId?: string | null;
            /** @enum {string|null} */
            churnKind?: "TERMINATED" | "DOWNSIZED" | null;
            /** Format: date */
            effectiveDate?: string | null;
            productRef?: string | null;
            quantityAfter?: number | null;
            quantityBefore?: number | null;
            quantityChurned?: number | null;
        };
        AssetChurnReport: {
            accountId?: string | null;
            /** Format: int32 */
            assetCount?: number;
            /** Format: int32 */
            eventCount?: number;
            events?: components["schemas"]["AssetChurnEventDto"][] | null;
            /** Format: date */
            periodEnd?: string | null;
            /** Format: date */
            periodStart?: string | null;
            quantityChurned?: number | null;
        };
        AssetDto: {
            accountId?: string | null;
            contractLineId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: date */
            effectiveEnd?: string | null;
            /** Format: date */
            effectiveStart?: string | null;
            entitlementId?: string | null;
            /** Format: int64 */
            id?: number | null;
            productRef?: string | null;
            quantity?: number | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "AMENDED" | "SUPERSEDED" | "TERMINATED" | null;
            /** Format: int64 */
            subscriptionId?: number | null;
            supersededBy?: string | null;
            supersedes?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
            uuid?: string | null;
        };
        AssetHistoryEntryDto: {
            accountId?: string | null;
            assetId?: string | null;
            contractLineId?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            effectiveEnd?: string | null;
            eventType?: string | null;
            predecessorAssetId?: string | null;
            productRef?: string | null;
            quantity?: number | null;
            sourceAmendmentId?: string | null;
            sourceApplyUnit?: string | null;
            /** Format: int64 */
            subscriptionId?: number | null;
            successorAssetId?: string | null;
        };
        CapacityTrueUpA4ModelsA4AssessmentRecord: {
            /** @enum {string|null} */
            aggregation?: "PEAK" | "AVERAGE" | "SUM" | "P95" | "END_OF_PERIOD" | null;
            amount?: number | null;
            /** Format: date-time */
            assessedAt?: string | null;
            assessedBy?: string | null;
            /** Format: uuid */
            assessmentId?: string | null;
            backdatingAmount?: number | null;
            billedPacks?: number | null;
            billedUnits?: number | null;
            carryForwardShortfall?: number | null;
            closedPeriodExistingAmount?: number | null;
            /** Format: uuid */
            closedPeriodExistingAssessmentId?: string | null;
            closedPeriodExistingSnapshotDigest?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            correctionApprovalRef?: string | null;
            currency?: string | null;
            deltaAmount?: number | null;
            entitlement?: number | null;
            fieldSources?: {
                [key: string]: string;
            } | null;
            idempotentReplay?: boolean;
            licenceAmount?: number | null;
            metricCode?: string | null;
            /** @enum {string|null} */
            outcome?: "NO_EXCEEDANCE" | "WITHIN_TOLERANCE" | "TRUE_UP_REQUIRED" | "FROZEN_SKIPPED" | null;
            packSize?: number | null;
            /** Format: uuid */
            parentAssessmentId?: string | null;
            peak?: number | null;
            /** Format: int32 */
            policyVersion?: number;
            /** @enum {string|null} */
            pricingMode?: "EXCESS_ONLY" | "CLIFF" | null;
            rawExcess?: number | null;
            /** @enum {string|null} */
            reviewHoldReason?: "NONE" | "UNATTESTED_SNAPSHOT_HOLD" | "DISPUTED_WINDOW_HOLD" | "INCOMPLETE_WINDOW_HOLD" | "SNAPSHOT_DIGEST_MISMATCH_HOLD" | "UNAUTHORIZED_CORRECTION_HOLD" | "POLICY_VALIDATION_HOLD" | null;
            roundingRule?: string | null;
            signedExceptionRef?: string | null;
            snapshotDigest?: string | null;
            /** Format: uuid */
            snapshotId?: string | null;
            /** @enum {string|null} */
            state?: "FINALIZED" | "CORRECTION_PROPOSED" | "REVIEW_REQUIRED" | "CLOSED_PERIOD_ALREADY_FINALIZED" | null;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            tolerancePct?: number | null;
            toleranceThreshold?: number | null;
            traceDigest?: string | null;
            unitRate?: number | null;
            /** Format: date-time */
            windowEnd?: string | null;
            /** Format: date-time */
            windowStart?: string | null;
        };
        CapacityTrueUpA4ModelsAssessA4SnapshotCommand: {
            /** Format: date */
            assessmentDate?: string | null;
            currency?: string | null;
            entitlement?: number | null;
            newContractTerms?: boolean | null;
            policyLayers?: components["schemas"]["TrueUpPolicyResolverPolicyFieldOverride"][] | null;
        };
        CapacityTrueUpA4ModelsAuthorizedCorrectionCommand: {
            approverActor?: string | null;
            /** Format: date */
            assessmentDate?: string | null;
            /** Format: uuid */
            correctedSnapshotId?: string | null;
            correctionApprovalRef?: string | null;
            currency?: string | null;
            entitlement?: number | null;
            newContractTerms?: boolean | null;
            policyLayers?: components["schemas"]["TrueUpPolicyResolverPolicyFieldOverride"][] | null;
        };
        CapacityTrueUpAssessmentDto: {
            /** @enum {string|null} */
            aggregation?: "PEAK" | "AVERAGE" | "SUM" | "P95" | "END_OF_PERIOD" | null;
            /** Format: date-time */
            assessedAt?: string | null;
            assessedBy?: string | null;
            /** Format: date */
            assessmentDate?: string | null;
            auditEntryHash?: string | null;
            backdatingAmount?: number | null;
            /** @enum {string|null} */
            backdatingRule?: "NONE" | "EFFECTIVE_DATE" | "PERIOD_START" | "FROM_FIRST_EXCEEDANCE" | "FROM_WINDOW_START" | null;
            carryForwardShortfall?: number | null;
            contractId?: string | null;
            contractedEntitlement?: number | null;
            currencyCode?: string | null;
            excessCoreMonths?: number | null;
            /** Format: uuid */
            id?: string | null;
            licenceAmount?: number | null;
            measuredUsage?: number | null;
            metricCode?: string | null;
            /** @enum {string|null} */
            outcome?: "NO_EXCEEDANCE" | "WITHIN_TOLERANCE" | "TRUE_UP_REQUIRED" | "FROZEN_SKIPPED" | null;
            overageMultiplier?: number | null;
            /** @enum {string|null} */
            overageRateMode?: "CONTRACTED" | "LIST" | "MULTIPLIER" | null;
            overageUnitRate?: number | null;
            packSize?: number | null;
            rawExceedance?: number | null;
            roundedOverageUnits?: number | null;
            snapshotFrozen?: boolean;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            toleranceThreshold?: number | null;
            traceDigest?: string | null;
            /** @enum {string|null} */
            trueDownRule?: "NEVER" | "AT_RENEWAL" | "ALLOWED" | null;
            trueUpAmount?: number | null;
            /** Format: uuid */
            winningPolicyId?: string | null;
            /** Format: int32 */
            winningPolicyVersion?: number | null;
            /** @enum {string|null} */
            winningScope?: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT" | null;
        };
        CapacityTrueUpPreviewDto: {
            /** @enum {string|null} */
            aggregation?: "PEAK" | "AVERAGE" | "SUM" | "P95" | "END_OF_PERIOD" | null;
            /** Format: date */
            assessmentDate?: string | null;
            backdatingAmount?: number | null;
            /** @enum {string|null} */
            backdatingRule?: "NONE" | "EFFECTIVE_DATE" | "PERIOD_START" | "FROM_FIRST_EXCEEDANCE" | "FROM_WINDOW_START" | null;
            carryForwardShortfall?: number | null;
            contractId?: string | null;
            contractedEntitlement?: number | null;
            currencyCode?: string | null;
            excessCoreMonths?: number | null;
            licenceAmount?: number | null;
            measuredUsage?: number | null;
            metricCode?: string | null;
            /** @enum {string|null} */
            outcome?: "NO_EXCEEDANCE" | "WITHIN_TOLERANCE" | "TRUE_UP_REQUIRED" | "FROZEN_SKIPPED" | null;
            overageMultiplier?: number | null;
            /** @enum {string|null} */
            overageRateMode?: "CONTRACTED" | "LIST" | "MULTIPLIER" | null;
            overageUnitRate?: number | null;
            packSize?: number | null;
            rawExceedance?: number | null;
            roundedOverageUnits?: number | null;
            snapshotFrozen?: boolean;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            toleranceThreshold?: number | null;
            traceDigest?: string | null;
            /** @enum {string|null} */
            trueDownRule?: "NEVER" | "AT_RENEWAL" | "ALLOWED" | null;
            trueUpAmount?: number | null;
            /** Format: uuid */
            winningPolicyId?: string | null;
            /** Format: int32 */
            winningPolicyVersion?: number | null;
            /** @enum {string|null} */
            winningScope?: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT" | null;
        };
        ClosePeriod: {
            agreementId?: string | null;
            /** Format: int32 */
            agreementVersion?: number;
            billedEvidenceRef?: string | null;
            /** Format: date */
            periodStart?: string | null;
            /** Format: int32 */
            revision?: number | null;
            /** Format: uuid */
            supersedes?: string | null;
        };
        CoTermDtosCandidateAgreementInput: {
            /** Format: uuid */
            agreementId: string;
            /** Format: date */
            currentEndDate: string;
        };
        CoTermDtosCoTermEvaluationRequest: {
            agreements: components["schemas"]["CoTermDtosCandidateAgreementInput"][];
            allowedBillingPeriodEndDates?: string[] | null;
            /** Format: uuid */
            anchorAgreementId?: string | null;
            /** Format: date */
            anchorDate?: string | null;
            /** @enum {string|null} */
            coTermMode?: "LATEST_END" | "EARLIEST_END" | "NONE" | "ALIGN_TO_AGREEMENT" | "ALIGN_TO_DATE" | null;
            enforceBillingPeriodBoundary?: boolean | null;
            /** Format: date */
            governingAgreementEnd?: string | null;
            lines?: components["schemas"]["CoTermDtosCoTermLineInput"][] | null;
            policyVersion?: string | null;
            /** @enum {string|null} */
            ratePolicy?: "RATES_CARRY_FORWARD" | "BLENDED" | null;
        };
        CoTermDtosCoTermEvaluationResponse: {
            agreementMergePerformed?: boolean;
            /** Format: uuid */
            anchorAgreementId?: string | null;
            /** Format: date */
            anchorDate?: string | null;
            creditWritten?: boolean;
            lineOutcomes?: components["schemas"]["CoTermDtosCoTermLineOutcome"][] | null;
            policyVersion?: string | null;
            /** Format: date */
            resolvedCoTermEndDate?: string | null;
            /** @enum {string|null} */
            resolvedMode?: "LATEST_END" | "EARLIEST_END" | "NONE" | "ALIGN_TO_AGREEMENT" | "ALIGN_TO_DATE" | null;
            /** @enum {string|null} */
            resolvedRatePolicy?: "RATES_CARRY_FORWARD" | "BLENDED" | null;
            shortened?: boolean;
            sourceAgreementActiveReference?: boolean;
            subscriptionsRetargeted?: boolean;
        };
        CoTermDtosCoTermLineInput: {
            /** Format: uuid */
            agreementId: string;
            /** Format: date */
            currentEndDate: string;
            /** Format: date */
            effectiveFrom?: string | null;
            includedInChange?: boolean | null;
            lineRef?: string | null;
        };
        CoTermDtosCoTermLineOutcome: {
            /** Format: uuid */
            agreementId?: string | null;
            creditWritten?: boolean;
            lineRef?: string | null;
            moved?: boolean;
            /** Format: date */
            previousEndDate?: string | null;
            /** Format: date */
            resolvedEndDate?: string | null;
            shortened?: boolean;
        };
        ContractPrecedenceDtosContractPrecedenceChainItemDto: {
            /** Format: uuid */
            contractId?: string | null;
            contractNumber?: string | null;
            /** Format: date */
            endDate?: string | null;
            precedenceFlag?: boolean;
            /** Format: uuid */
            priorContractId?: string | null;
            /** Format: date */
            startDate?: string | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "EXPIRED" | "TERMINATED" | null;
        };
        ContractPrecedenceDtosContractPrecedenceStateDto: {
            chain?: components["schemas"]["ContractPrecedenceDtosContractPrecedenceChainItemDto"][] | null;
            /** Format: uuid */
            contractId?: string | null;
            contractNumber?: string | null;
            precedenceFlag?: boolean;
            /** Format: uuid */
            priorContractId?: string | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "EXPIRED" | "TERMINATED" | null;
        };
        ContractPrecedenceDtosTransferPrecedenceRequest: {
            /** Format: uuid */
            amendmentDocumentId: string;
            governingAgreementRef?: string | null;
            reason?: string | null;
            successorContractNumber: string;
            /** Format: date */
            successorEndDate?: string | null;
            /** Format: date */
            successorStartDate?: string | null;
        };
        ContractPrecedenceDtosTransferPrecedenceResponse: {
            /** Format: uuid */
            amendmentDocumentId?: string | null;
            /** @enum {string|null} */
            amendmentMode?: "AMEND_IN_PLACE" | "NEW_CONTRACT" | null;
            establishedAuditEntryHash?: string | null;
            /** Format: uuid */
            originalContractId?: string | null;
            originalContractNumber?: string | null;
            /** @enum {string|null} */
            originalContractStatus?: "ACTIVE" | "EXPIRED" | "TERMINATED" | null;
            originalPrecedenceFlag?: boolean;
            /** Format: int32 */
            retargetedSubscriptionsCount?: number;
            /** Format: uuid */
            successorContractId?: string | null;
            successorContractNumber?: string | null;
            /** @enum {string|null} */
            successorContractStatus?: "ACTIVE" | "EXPIRED" | "TERMINATED" | null;
            successorPrecedenceFlag?: boolean;
            /** Format: uuid */
            successorPriorContractId?: string | null;
            transferredAuditEntryHash?: string | null;
        };
        ContractVisibilityDtosAuditVisibilityResponse: {
            allowed?: boolean;
            auditEventIds?: string[] | null;
            /** Format: uuid */
            contractId?: string | null;
            ownershipEvents?: components["schemas"]["ContractVisibilityDtosOwnershipAuditEventDto"][] | null;
            /** Format: int32 */
            writes?: number;
        };
        ContractVisibilityDtosContractOwnershipDto: {
            /** Format: uuid */
            contractId?: string | null;
            documentsRevised?: boolean;
            ownerActorId?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
        };
        ContractVisibilityDtosEvaluateVisibilityRequest: {
            /** @enum {string|null} */
            action?: "READ" | "READ_AUDIT" | "EDIT" | "SUBMIT" | "APPROVE" | "EXECUTE" | "TRANSFER_OWNER" | null;
        };
        ContractVisibilityDtosEvaluateVisibilityResponse: {
            /** @enum {string|null} */
            action?: "READ" | "READ_AUDIT" | "EDIT" | "SUBMIT" | "APPROVE" | "EXECUTE" | "TRANSFER_OWNER" | null;
            allowed?: boolean;
            breakGlassRequired?: boolean;
            /** Format: uuid */
            contractId?: string | null;
            ownerActorId?: string | null;
            /** Format: int32 */
            writes?: number;
        };
        ContractVisibilityDtosOwnershipAuditEventDto: {
            /** Format: uuid */
            contractId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: uuid */
            eventId?: string | null;
            eventType?: string | null;
            newOwnerId?: string | null;
            performedBy?: string | null;
            previousOwnerId?: string | null;
            reason?: string | null;
        };
        ContractVisibilityDtosTransferOwnerRequest: {
            newOwnerId?: string | null;
            reason?: string | null;
        };
        CreateAmendment: {
            /** Format: date */
            actionDate?: string | null;
            backdatingReasonCode?: string | null;
            /** Format: date */
            contractEffectiveDate?: string | null;
            currency?: string | null;
            inputsSnapshotRef?: string | null;
            intent?: string | null;
            /** Format: uuid */
            lifecycleChangeId?: string | null;
            /** Format: int32 */
            lifecycleChangeRevision?: number;
            lines?: components["schemas"]["LineCommand"][] | null;
            /** @enum {string|null} */
            signaturePolicy?: "WET" | "E_SIGN" | "CLICK_THROUGH" | "NOTICE_ONLY" | "NOT_REQUIRED" | null;
            /** Format: uuid */
            targetQuoteId?: string | null;
        };
        CreateMeterDefinitionRequest: {
            active?: boolean | null;
            description?: string | null;
            displayName: string;
            /** Format: int32 */
            lateArrivalGraceHours?: number | null;
            /** @enum {string} */
            metricCategory: "CORE" | "PVU" | "TB" | "SESSION" | "API_CALL" | "OTHER";
            metricCode: string;
            unitOfMeasure: string;
        };
        CreateRenewalOpportunityRequest: {
            /** Format: int32 */
            renewalTermMonths?: number | null;
        };
        DocumentApplyControllerApplyPins: {
            pins?: components["schemas"]["DocumentApplyControllerApplyPinsPin"][] | null;
        };
        DocumentApplyControllerApplyPinsPin: {
            pricebookVersion?: string | null;
            /** Format: int32 */
            unitNo?: number | null;
        };
        DocumentApplyControllerApplyView: {
            /** Format: uuid */
            documentId?: string | null;
            replayed?: boolean;
            status?: string | null;
            unitOutcomes?: components["schemas"]["DocumentApplyControllerApplyViewUnitOutcome"][] | null;
        };
        DocumentApplyControllerApplyViewUnitOutcome: {
            outcome?: string | null;
            reason?: string | null;
            /** Format: int32 */
            unitId?: number | null;
        };
        EvaluateTrueUpRequest: {
            /** Format: date */
            assessmentDate: string;
            candidatePolicies?: components["schemas"]["TrueUpPolicyRule"][] | null;
            contractId?: string | null;
            contractedEntitlement: number;
            currencyCode: string;
            metricCode: string;
            snapshotFrozen?: boolean | null;
            subscriptionId: string;
        };
        FulfillmentDecompositionDtosDecomposeFulfillmentRequest: {
            /** Format: uuid */
            documentId?: string | null;
            units?: components["schemas"]["FulfillmentDecompositionDtosDecomposeUnitInput"][] | null;
        };
        FulfillmentDecompositionDtosDecomposeFulfillmentResponse: {
            /** Format: int32 */
            blockedCount?: number;
            /** Format: uuid */
            documentId?: string | null;
            erpSyncDispatched?: boolean;
            noOpUnits?: components["schemas"]["FulfillmentDecompositionDtosPlannedFulfillmentOperation"][] | null;
            orderServiceCalled?: boolean;
            persistedRequests?: components["schemas"]["FulfillmentDecompositionDtosFulfillmentRequestView"][] | null;
        };
        FulfillmentDecompositionDtosDecomposeUnitInput: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            catalogRelationshipRef?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            entitlementEndDate?: string | null;
            /** @enum {string|null} */
            licenseModel?: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION" | null;
            onPremMapped?: boolean | null;
            skuReplacement?: boolean | null;
            /** Format: int32 */
            unitNo?: number;
        };
        FulfillmentDecompositionDtosFulfillmentRequestView: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            blockingReason?: string | null;
            compensatable?: boolean;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            /** Format: int32 */
            dependencyOrder?: number;
            /** Format: uuid */
            documentId?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** @enum {string|null} */
            licenseModel?: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION" | null;
            /** Format: date */
            notBefore?: string | null;
            /** @enum {string|null} */
            operation?: "PROVISION" | "MODIFY" | "EXTEND" | "REVOKE" | "REGENERATE" | null;
            requiresReplacementEvidence?: boolean;
            /** @enum {string|null} */
            status?: "PENDING" | "SCHEDULED" | "BLOCKED" | "COMPLETED" | null;
            /** Format: int32 */
            unitNo?: number;
        };
        FulfillmentDecompositionDtosPlannedFulfillmentOperation: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            blockingReason?: string | null;
            compensatable?: boolean;
            /** Format: int32 */
            dependencyOrder?: number;
            /** @enum {string|null} */
            licenseModel?: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION" | null;
            noOp?: boolean;
            /** Format: date */
            notBefore?: string | null;
            /** @enum {string|null} */
            operation?: "PROVISION" | "MODIFY" | "EXTEND" | "REVOKE" | "REGENERATE" | null;
            requiresReplacementEvidence?: boolean;
            reservedOperation?: string | null;
            /** @enum {string|null} */
            status?: "PENDING" | "SCHEDULED" | "BLOCKED" | "COMPLETED" | null;
            /** Format: int32 */
            unitNo?: number;
        };
        IngestUsageRequest: {
            contractId?: string | null;
            idempotencyKey: string;
            lateArrival?: boolean | null;
            metricCode: string;
            quantity: number;
            sourceReference?: string | null;
            sourceSystem: string;
            subscriptionId: string;
            unitOfMeasure?: string | null;
            /** Format: date-time */
            windowEnd: string;
            /** Format: date-time */
            windowStart: string;
        };
        InstalledAssetDto: {
            accountId?: string | null;
            assetId?: string | null;
            contractLineId?: string | null;
            /** Format: date */
            effectiveEnd?: string | null;
            /** Format: date */
            effectiveStart?: string | null;
            productRef?: string | null;
            quantity?: number | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "AMENDED" | "SUPERSEDED" | "TERMINATED" | null;
            /** Format: int64 */
            subscriptionId?: number | null;
        };
        LicenceSurrenderDtosConfirmRevocationRequest: {
            /** Format: date */
            effectiveAt?: string | null;
            replacementConfirmed?: boolean | null;
            revocationEvidenceRef?: string | null;
        };
        LicenceSurrenderDtosPerpetualLicenceSurrenderDto: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            /** Format: date */
            commercialRightsEndDate?: string | null;
            /** @enum {string|null} */
            commitmentStatus?: "ACTIVE" | "SURRENDER_PENDING" | "SURRENDERED" | null;
            /** Format: uuid */
            contractId?: string | null;
            convertedFromLineIds?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            /** Format: uuid */
            documentId?: string | null;
            /** Format: date */
            entitlementEndDate?: string | null;
            /** Format: uuid */
            id?: string | null;
            idempotentReplay?: boolean;
            /** Format: date */
            notBefore?: string | null;
            replacementConfirmed?: boolean;
            revocationEvidenceRef?: string | null;
            /** @enum {string|null} */
            revokeStatus?: "SCHEDULED" | "CONFIRMED" | null;
            /** Format: date-time */
            revokedAt?: string | null;
            revokedBy?: string | null;
            /** Format: uuid */
            sourceLineId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            /** @enum {string|null} */
            terminationDisposition?: "ORDINARY_TERMINATE" | "PERPETUAL_SURRENDER" | null;
        };
        LicenceSurrenderDtosScheduleSurrenderRequest: {
            actionCode?: string | null;
            /** Format: uuid */
            contractId: string;
            convertedFromLineIds?: string[] | null;
            /** Format: uuid */
            documentId: string;
            /** Format: date */
            entitlementEndDate?: string | null;
            /** Format: uuid */
            sourceLineId: string;
            /** @enum {string|null} */
            terminationDisposition?: "ORDINARY_TERMINATE" | "PERPETUAL_SURRENDER" | null;
        };
        LifecycleDryRunDtosDryRunAuditDisposition: {
            chainAppended?: boolean;
            outboxStaged?: boolean;
            reason?: string | null;
        };
        LifecycleDryRunDtosDryRunPins: {
            configurationHash?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            policyVersion?: string | null;
            pricebookVersion?: string | null;
            /** Format: int64 */
            subscriptionId?: number | null;
        };
        LifecycleDryRunDtosDryRunPreviewRequest: {
            configurationHash?: string | null;
            /** Format: uuid */
            contractId: string;
            /** Format: int64 */
            expectedCommercialRevision?: number | null;
            /** @enum {string|null} */
            mode?: "LIFECYCLE_CHANGE_PREVIEW" | "TRUE_UP_SNAPSHOT" | null;
            policyVersion?: string | null;
            pricebookVersion?: string | null;
            /** Format: int64 */
            subscriptionId?: number | null;
            trueUp?: components["schemas"]["LifecycleDryRunDtosTrueUpSnapshotInput"] | null;
        };
        LifecycleDryRunDtosDryRunPreviewResponse: {
            /** @enum {string|null} */
            applyOutcome?: "WOULD_APPLY" | "WOULD_BLOCK" | null;
            audit?: components["schemas"]["LifecycleDryRunDtosDryRunAuditDisposition"] | null;
            blockingCodes?: string[] | null;
            confirmedPrice?: boolean;
            dryRun?: boolean;
            /** @enum {string|null} */
            mode?: "LIFECYCLE_CHANGE_PREVIEW" | "TRUE_UP_SNAPSHOT" | null;
            /** Format: int64 */
            observedCommercialRevision?: number;
            persisted?: boolean;
            pins?: components["schemas"]["LifecycleDryRunDtosDryRunPins"] | null;
            /** Format: int64 */
            projectedCommercialRevision?: number;
            trueUp?: components["schemas"]["LifecycleDryRunDtosTrueUpSummary"] | null;
        };
        LifecycleDryRunDtosReversibilityCheckResponse: {
            /** Format: uuid */
            contractId?: string | null;
            /** Format: int32 */
            currentRevisionNo?: number | null;
            /** @enum {string|null} */
            currentStatus?: "DRAFT" | "IN_REVIEW" | "APPROVED" | "OUT_FOR_SIGNATURE" | "REJECTED" | "EXECUTED" | "WITHDRAWN" | "APPLIED" | "PARTIALLY_APPLIED" | "APPLY_BLOCKED" | "VOID" | null;
            deleteAllowed?: boolean;
            /** Format: uuid */
            documentId?: string | null;
            guidance?: string | null;
            ratePeriodRewriteAllowed?: boolean;
            /** @enum {string|null} */
            remedy?: "REMEDY_NEW_REVISION" | "REMEDY_CORRECTING_AMENDMENT" | "TERMINAL_NOT_REVERSIBLE" | null;
            reversibleInPlace?: boolean;
            voidAllowed?: boolean;
        };
        LifecycleDryRunDtosTrueUpSnapshotInput: {
            committedQuantity?: number | null;
            currencyCode?: string | null;
            measuredQuantity?: number | null;
            metricCode?: string | null;
            unitRate?: number | null;
        };
        LifecycleDryRunDtosTrueUpSummary: {
            committedQuantity?: number | null;
            currencyCode?: string | null;
            estimatedCharge?: number | null;
            measuredQuantity?: number | null;
            metricCode?: string | null;
            overageQuantity?: number | null;
            unitRate?: number | null;
        };
        LifecycleWorkQueueDtosQueueAssignmentResponse: {
            assigneeActorId?: string | null;
            copiedTable?: boolean;
            /** Format: uuid */
            documentId?: string | null;
            /** Format: date */
            dueOn?: string | null;
            /** Format: uuid */
            lifecycleChangeId?: string | null;
        };
        LifecycleWorkQueueDtosUpdateQueueAssignmentRequest: {
            assigneeId?: string | null;
            /** Format: date */
            dueOn?: string | null;
            reason?: string | null;
        };
        LifecycleWorkQueueDtosWorkQueueItemDto: {
            assigneeActorId?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: uuid */
            documentId?: string | null;
            /** Format: date */
            dueOn?: string | null;
            intent?: string | null;
            /** Format: uuid */
            lifecycleChangeId?: string | null;
            ownerActorId?: string | null;
            status?: string | null;
        };
        LifecycleWorkQueueDtosWorkQueueListResponse: {
            copiedTable?: boolean;
            includeTerminal?: boolean;
            items?: components["schemas"]["LifecycleWorkQueueDtosWorkQueueItemDto"][] | null;
            /** @enum {string|null} */
            queue?: "RENEWALS" | "AMENDMENTS" | null;
        };
        LineCommand: {
            /** @enum {string|null} */
            action?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            /** Format: int32 */
            applicationUnitNo?: number;
            /** @enum {string|null} */
            category?: "INITIAL_SALE" | "RENEWAL" | "UPSELL" | "DOWNSELL" | "CROSS_SELL" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CANCELLATION" | "TERMS_AND_CONDITIONS" | "TRANSFER" | "TRUE_UP" | null;
            /** Format: uuid */
            changeLineRef?: string | null;
            /** @enum {string|null} */
            chargeType?: "RECURRING" | "ONE_TIME" | "USAGE" | null;
            deltaQty?: number | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            endQty?: number | null;
            /** Format: int64 */
            observedCommercialRevision?: number;
            /** @enum {string|null} */
            policySlot?: "AMENDMENT" | "RENEWAL" | "PRICE_LOCK" | "TRUE_UP" | "MAINTENANCE" | "CONVERSION" | null;
            /** @enum {string|null} */
            priceAsOf?: "ACTION_DATE" | "EFFECTIVE_DATE" | "LINE_START" | null;
            /** @enum {string|null} */
            semantics?: "DELTA" | "ABSOLUTE" | "REPLACE" | null;
            sourceAcceptedLineUuid?: string | null;
            startQty?: number | null;
            /** Format: uuid */
            targetSubscriptionId?: string | null;
            /** @enum {string|null} */
            targetType?: "SUBSCRIPTION" | "ENTITLEMENT" | "ONE_TIME" | "NONE" | null;
        };
        LineView: {
            /** @enum {string|null} */
            businessCategory?: "INITIAL_SALE" | "RENEWAL" | "UPSELL" | "DOWNSELL" | "CROSS_SELL" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CANCELLATION" | "TERMS_AND_CONDITIONS" | "TRANSFER" | "TRUE_UP" | null;
            /** Format: uuid */
            changeLineRef?: string | null;
            configurationHash?: string | null;
            policyDecisionId?: string | null;
            pricebookVersion?: string | null;
            productExternalId?: string | null;
            /** Format: int32 */
            revisionNo?: number;
            sourceAcceptedLineUuid?: string | null;
        };
        MeterDefinitionDto: {
            active?: boolean;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            description?: string | null;
            displayName?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: int32 */
            lateArrivalGraceHours?: number;
            /** @enum {string|null} */
            metricCategory?: "CORE" | "PVU" | "TB" | "SESSION" | "API_CALL" | "OTHER" | null;
            metricCode?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            unitOfMeasure?: string | null;
        };
        MeterProvenanceDtosAttestReadingRequest: {
            attestationMethod: string;
        };
        MeterProvenanceDtosCorrectReadingRequest: {
            idempotencyKey: string;
            quantity: number;
            /** @enum {string|null} */
            sourceKind?: "CUSTOMER_DECLARATION" | "LICENCE_SERVER_LOG" | "INTERNAL_TELEMETRY" | null;
            sourceReference?: string | null;
            sourceSystem?: string | null;
        };
        MeterProvenanceDtosCorrectReadingResponse: {
            priorReading?: components["schemas"]["MeterProvenanceDtosUsageReadingProvenanceDto"] | null;
            supersedingReading?: components["schemas"]["MeterProvenanceDtosUsageReadingProvenanceDto"] | null;
        };
        MeterProvenanceDtosCreateSnapshotRequest: {
            /** Format: uuid */
            contractId: string;
            metricCode: string;
            policyVersion: string;
            subscriptionId: string;
            usageRecordIds?: string[] | null;
            /** Format: date-time */
            windowEnd: string;
            /** Format: date-time */
            windowStart: string;
        };
        MeterProvenanceDtosMeterReadingDisputeDto: {
            applied?: boolean;
            /** Format: uuid */
            id?: string | null;
            /** Format: date-time */
            openedAt?: string | null;
            openedBy?: string | null;
            postFreeze?: boolean;
            reason?: string | null;
            reopensSnapshot?: boolean;
            /** Format: uuid */
            snapshotId?: string | null;
            /** @enum {string|null} */
            status?: "OPEN" | "CREDIT_NOTE_PROPOSED" | "RESOLVED" | "REJECTED" | null;
            /** Format: uuid */
            usageRecordId?: string | null;
            writesSnapshot?: boolean;
        };
        MeterProvenanceDtosOpenMeterDisputeRequest: {
            reason: string;
            /** Format: uuid */
            snapshotId?: string | null;
            /** Format: uuid */
            usageRecordId: string;
        };
        MeterProvenanceDtosSnapshotReadingDto: {
            /** Format: uuid */
            id?: string | null;
            pinnedDigest?: string | null;
            pinnedQuantity?: number | null;
            /** @enum {string|null} */
            pinnedStatus?: "PROVISIONAL" | "ATTESTED" | "DISPUTED" | "CORRECTED" | null;
            /** Format: uuid */
            usageRecordId?: string | null;
        };
        MeterProvenanceDtosTrueUpMeterSnapshotDto: {
            contentHash?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: date-time */
            frozenAt?: string | null;
            frozenBy?: string | null;
            /** Format: uuid */
            id?: string | null;
            metricCode?: string | null;
            policyVersion?: string | null;
            readings?: components["schemas"]["MeterProvenanceDtosSnapshotReadingDto"][] | null;
            /** @enum {string|null} */
            status?: "OPEN" | "FROZEN" | null;
            subscriptionId?: string | null;
            /** Format: date-time */
            windowEnd?: string | null;
            /** Format: date-time */
            windowStart?: string | null;
        };
        MeterProvenanceDtosUsageReadingProvenanceDto: {
            attestationMethod?: string | null;
            /** Format: date-time */
            attestedAt?: string | null;
            attestedBy?: string | null;
            contractId?: string | null;
            /** Format: uuid */
            id?: string | null;
            metricCode?: string | null;
            payloadDigest?: string | null;
            quantity?: number | null;
            /** @enum {string|null} */
            readingStatus?: "PROVISIONAL" | "ATTESTED" | "DISPUTED" | "CORRECTED" | null;
            /** @enum {string|null} */
            sourceKind?: "CUSTOMER_DECLARATION" | "LICENCE_SERVER_LOG" | "INTERNAL_TELEMETRY" | null;
            subscriptionId?: string | null;
            /** Format: uuid */
            supersedesRecordId?: string | null;
            unitOfMeasure?: string | null;
            /** Format: date-time */
            windowEnd?: string | null;
            /** Format: date-time */
            windowStart?: string | null;
        };
        MigrationPhaseDtosCoexistenceCheckResponse: {
            acceptancePath?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            headerWritten?: boolean;
            oq11FlagChanged?: boolean;
            /** Format: int64 */
            subscriptionId?: number | null;
        };
        MigrationPhaseDtosExpansionApprovalEvidence: {
            approvalReference?: string | null;
            dryRunVerified?: boolean | null;
            ownerApprovalActor?: string | null;
            /** Format: date-time */
            ownerApprovalTimestamp?: string | null;
            restorePointId?: string | null;
        };
        MigrationPhaseDtosManifestFilter: {
            productLine?: string | null;
            region?: string | null;
            segment?: string | null;
        };
        MigrationPhaseDtosManifestMetadata: {
            productLine?: string | null;
            region?: string | null;
            segment?: string | null;
        };
        MigrationPhaseDtosPhaseExpansionValidationRequest: {
            candidateSubscriptionIds?: number[] | null;
            dryRunVerified?: boolean | null;
            /** Format: date */
            executionDate?: string | null;
            filter?: components["schemas"]["MigrationPhaseDtosManifestFilter"] | null;
            ownerApprovalActor?: string | null;
            /** Format: date-time */
            ownerApprovalTimestamp?: string | null;
            restorePointId?: string | null;
            subscriptionMetadata?: {
                [key: string]: components["schemas"]["MigrationPhaseDtosManifestMetadata"];
            } | null;
            /** Format: date */
            windowEndDate?: string | null;
        };
        MigrationPhaseDtosPhaseExpansionValidationResponse: {
            backfillInvoked?: boolean;
            drg657TrackSeparate?: boolean;
            drg660TrackSeparate?: boolean;
            excludedSubscriptionIds?: number[] | null;
            expansionApplied?: boolean;
            expansionValidated?: boolean;
            headerWritten?: boolean;
            matchedSubscriptionIds?: number[] | null;
            oq11FlagChanged?: boolean;
            ownerApprovalActor?: string | null;
            /** Format: date-time */
            ownerApprovalTimestamp?: string | null;
            restorePointId?: string | null;
            s7HeadersOnly?: boolean;
            syntheticHistoryIncluded?: boolean;
        };
        MigrationPhaseDtosPhaseManifestPreviewRequest: {
            approvalEvidence?: components["schemas"]["MigrationPhaseDtosExpansionApprovalEvidence"] | null;
            /** Format: date */
            executionDate?: string | null;
            expansionApproved?: boolean | null;
            filter?: components["schemas"]["MigrationPhaseDtosManifestFilter"] | null;
            subscriptionMetadata?: {
                [key: string]: components["schemas"]["MigrationPhaseDtosManifestMetadata"];
            } | null;
            /** Format: date */
            windowEndDate?: string | null;
        };
        MigrationPhaseDtosPhaseManifestPreviewResponse: {
            backfillInvoked?: boolean;
            drg657TrackSeparate?: boolean;
            drg660TrackSeparate?: boolean;
            excludedSubscriptionIds?: number[] | null;
            /** Format: date */
            executionDate?: string | null;
            headerWritten?: boolean;
            manifestSubscriptionIds?: number[] | null;
            oq11FlagChanged?: boolean;
            s7HeadersOnly?: boolean;
            syntheticHistoryIncluded?: boolean;
            /** Format: date */
            windowEndDate?: string | null;
            /** Format: date */
            windowStartDate?: string | null;
        };
        MinimumSpendAgreement: {
            /** @enum {string|null} */
            billing?: "ARREARS" | "PREPAID" | null;
            /** @enum {string|null} */
            carry?: "CARRY" | "EXPIRE" | null;
            currency?: string | null;
            eligibleSkus?: string[] | null;
            /** Format: date */
            end?: string | null;
            excludedFees?: string[] | null;
            id?: string | null;
            minimum?: number | null;
            /** @enum {string|null} */
            rounding?: "USD_TIER_HALF_UP_V1" | null;
            /** Format: date */
            start?: string | null;
            /** Format: int32 */
            version?: number;
        };
        MinimumSpendCharge: {
            currency?: string | null;
            fee?: string | null;
            id?: string | null;
            scheduleId?: string | null;
            /** Format: int32 */
            scheduleVersion?: number;
            /** Format: date */
            serviceDate?: string | null;
            sku?: string | null;
            tiers?: number[] | null;
        };
        MinimumSpendCredit: {
            amount?: number | null;
            /** Format: date */
            expiresOn?: string | null;
            id?: string | null;
            /** Format: int32 */
            priority?: number;
            /** @enum {string|null} */
            treatment?: "PAYMENT" | "PRICE_REDUCTION" | null;
        };
        MinimumSpendDrawdown: {
            credit?: components["schemas"]["MinimumSpendCredit"] | null;
            expired?: boolean;
            remaining?: number | null;
            used?: number | null;
        };
        MinimumSpendLine: {
            amount?: number | null;
            charge?: components["schemas"]["MinimumSpendCharge"] | null;
            /** @enum {string|null} */
            reason?: "ELIGIBLE" | "WINDOW" | "SKU" | "FEE" | null;
        };
        MinimumSpendResult: {
            carryForward?: components["schemas"]["MinimumSpendCredit"][] | null;
            drawdowns?: components["schemas"]["MinimumSpendDrawdown"][] | null;
            due?: number | null;
            eligibleBilled?: number | null;
            eligibleGross?: number | null;
            excluded?: number | null;
            lines?: components["schemas"]["MinimumSpendLine"][] | null;
            payment?: number | null;
            priceReduction?: number | null;
            remainingMinimum?: number | null;
        };
        ObligationDto: {
            /** Format: uuid */
            contractId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            description?: string | null;
            /** Format: date */
            dueDate?: string | null;
            /** Format: date-time */
            fulfilledAt?: string | null;
            fulfilledBy?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** @enum {string|null} */
            status?: "OPEN" | "FULFILLED" | "BREACHED" | null;
            title?: string | null;
            /** @enum {string|null} */
            type?: "SLA" | "DELIVERABLE" | null;
        };
        OneTimeChargeDtosBillingChargeFieldContractDto: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            /** @enum {string|null} */
            chargeType?: "RECURRING" | "ONE_TIME" | "USAGE" | null;
            contractVersion?: string | null;
            currencyCode?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            netAmount?: number | null;
            outboundDispatchEnabled?: boolean;
            productExternalId?: string | null;
            quantity?: number | null;
            retroactiveServicePeriod?: boolean;
            /** Format: date */
            servicePeriodEnd?: string | null;
            /** Format: date */
            servicePeriodStart?: string | null;
            taxCode?: string | null;
            unitPrice?: number | null;
        };
        OneTimeChargeDtosValidateOneTimeChargeRequest: {
            /** @enum {string|null} */
            actionCode?: "ADD" | "UPDATE" | "REMOVE" | "NO_CHANGE" | "RENEW" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CONVERT_METRIC" | "SUSPEND" | "RESUME" | "TERMINATE" | null;
            chargeType?: string | null;
            /** Format: date */
            contractEffectiveDate?: string | null;
            currencyCode?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            netAmount?: number | null;
            productExternalId?: string | null;
            quantity?: number | null;
            /** Format: date */
            servicePeriodEnd?: string | null;
            /** Format: date */
            servicePeriodStart?: string | null;
            taxCode?: string | null;
            unitPrice?: number | null;
        };
        OpenRevision: {
            /** Format: date */
            actionDate?: string | null;
            backdatingReasonCode?: string | null;
            /** Format: date */
            contractEffectiveDate?: string | null;
            inputsSnapshotRef?: string | null;
            /** Format: uuid */
            lifecycleChangeId?: string | null;
            /** Format: int32 */
            lifecycleChangeRevision?: number;
            lines?: components["schemas"]["LineCommand"][] | null;
            /** Format: uuid */
            targetQuoteId?: string | null;
            /** Format: int32 */
            version?: number;
        };
        PageSubscriptionDto: {
            content?: components["schemas"]["SubscriptionDto"][];
            empty?: boolean;
            first?: boolean;
            last?: boolean;
            /** Format: int32 */
            number?: number;
            /** Format: int32 */
            numberOfElements?: number;
            pageable?: components["schemas"]["Pageable"];
            /** Format: int32 */
            size?: number;
            sort?: components["schemas"]["Sort"];
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        Pageable: {
            /** Format: int64 */
            offset?: number;
            /** Format: int32 */
            pageNumber?: number;
            /** Format: int32 */
            pageSize?: number;
            paged?: boolean;
            sort?: components["schemas"]["Sort"];
            unpaged?: boolean;
        };
        PerpetualMaintenanceDtosContractLineDto: {
            acceptedLineUuid?: string | null;
            /** @enum {string|null} */
            chargeType?: "RECURRING" | "ONE_TIME" | "USAGE" | null;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            /** Format: uuid */
            id?: string | null;
            isPermanent?: boolean;
            /** @enum {string|null} */
            licenseModel?: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION" | null;
            /** Format: int32 */
            lineNo?: number | null;
            productExternalId?: string | null;
            productName?: string | null;
            quantity?: number | null;
            quoteId?: string | null;
            /** Format: uuid */
            relatedPerpetualLineId?: string | null;
            /** @enum {string|null} */
            status?: "PENDING" | "ACTIVE" | "SUPERSEDED" | "TERMINATED" | null;
            /** Format: uuid */
            tenantId?: string | null;
        };
        PerpetualMaintenanceDtosRegisterLicensedLineRequest: {
            acceptedLineUuid: string;
            /** @enum {string} */
            chargeType: "RECURRING" | "ONE_TIME" | "USAGE";
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            isPermanent?: boolean | null;
            /** @enum {string} */
            licenseModel: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION";
            /** Format: int32 */
            lineNo: number;
            productExternalId: string;
            productName?: string | null;
            quantity: number;
            quoteId?: string | null;
            /** Format: uuid */
            relatedPerpetualLineId?: string | null;
            /** @enum {string|null} */
            status?: "PENDING" | "ACTIVE" | "SUPERSEDED" | "TERMINATED" | null;
        };
        PerpetualMaintenanceDtosRenewalEligibilityRequest: {
            /** @enum {string} */
            action: "RENEW" | "REMOVE" | "NO_CHANGE" | "VERSION_DATE_REFRESH";
            /** Format: uuid */
            contractLineId: string;
        };
        PerpetualMaintenanceDtosRenewalEligibilityResponse: {
            /** Format: uuid */
            contractId?: string | null;
            /** Format: uuid */
            contractLineId?: string | null;
            eligible?: boolean;
            isPermanent?: boolean;
            licenceRenewed?: boolean | null;
            /** @enum {string|null} */
            licenseModel?: "PERPETUAL" | "TERM_LICENSE" | "MAINTENANCE" | "SUBSCRIPTION" | null;
            linkedActiveMaintenanceLineIds?: string[] | null;
            reason?: string | null;
            refusalCode?: string | null;
            /** Format: uuid */
            relatedPerpetualLineId?: string | null;
            /** @enum {string|null} */
            requestedAction?: "RENEW" | "REMOVE" | "NO_CHANGE" | "VERSION_DATE_REFRESH" | null;
            /** @enum {string|null} */
            resultingAction?: "RENEW" | "REMOVE" | "NO_CHANGE" | "VERSION_DATE_REFRESH" | null;
        };
        PinnedRateSchedule: {
            currencyCode?: string | null;
            metricCode?: string | null;
            rateScheduleUuid?: string | null;
            /** Format: int32 */
            rateScheduleVersion?: number;
            /** @enum {string|null} */
            tierModel?: "GRADUATED" | "VOLUME" | "STAIRSTEP" | null;
            tiers?: components["schemas"]["PinnedRateTier"][] | null;
        };
        PinnedRateTier: {
            flatFee?: number | null;
            lowerBound?: number | null;
            /** Format: int32 */
            tierOrder?: number;
            unitRate?: number | null;
            upperBound?: number | null;
        };
        RampScheduleDto: {
            activeArr?: number | null;
            activeMrr?: number | null;
            /** Format: uuid */
            canonicalCustomerAccountId?: string;
            canonicalLinkageVerified?: boolean;
            /** Format: int64 */
            commercialRevision?: number | null;
            currencyCode?: string | null;
            customerId?: string | null;
            /** Format: date */
            endDate?: string | null;
            exitArr?: number | null;
            exitMrr?: number | null;
            lines?: components["schemas"]["RampScheduleDtoLine"][] | null;
            /** Format: date */
            startDate?: string | null;
            /** @enum {string|null} */
            status?: "PENDING" | "ACTIVE" | "SUSPENDED" | "CANCELLED" | "EXPIRED" | null;
            /** Format: int64 */
            subscriptionId?: number;
            subscriptionNumber?: string | null;
        };
        RampScheduleDtoLine: {
            acceptedLineUuid?: string | null;
            /** Format: date */
            billingAnchorDate?: string | null;
            billingFrequency?: string | null;
            /** Format: uuid */
            canonicalContractLineId?: string;
            lineItemType?: string | null;
            periods?: components["schemas"]["RampScheduleDtoPeriod"][] | null;
            productExternalId?: string | null;
            productName?: string | null;
            productType?: string | null;
            provenance?: string | null;
        };
        RampScheduleDtoPeriod: {
            applied?: boolean;
            /** Format: date */
            contractedEndDate?: string;
            /** Format: date */
            endDate?: string;
            grossPeriodAmount?: number;
            migrationCredit?: number;
            /** Format: int32 */
            months?: number;
            netMonthly?: number;
            netUnitPrice?: number;
            periodAmount?: number;
            quantity?: number;
            retired?: boolean;
            /** Format: int32 */
            sequence?: number;
            /** Format: date */
            startDate?: string;
            /** Format: int32 */
            startMonth?: number;
        };
        RateUsagePeriodRequest: {
            /** Format: date */
            billingPeriodEnd: string;
            /** Format: date */
            billingPeriodStart: string;
            contractId?: string | null;
            includeLateArrivals?: boolean | null;
            schedule: components["schemas"]["PinnedRateSchedule"];
            subscriptionId: string;
        };
        RatedTierSlice: {
            flatFee?: number | null;
            lowerBound?: number | null;
            quantityInTier?: number | null;
            tierAmount?: number | null;
            /** Format: int32 */
            tierOrder?: number;
            unitRate?: number | null;
            upperBound?: number | null;
        };
        RatedUsagePeriodDto: {
            auditEntryHash?: string | null;
            /** Format: date */
            billingPeriodEnd?: string | null;
            /** Format: date */
            billingPeriodStart?: string | null;
            contractId?: string | null;
            currencyCode?: string | null;
            effectiveUnitRate?: number | null;
            /** Format: int32 */
            excludedLateCount?: number;
            frozen?: boolean;
            /** Format: uuid */
            id?: string | null;
            /** Format: int32 */
            includedRecordCount?: number;
            metricCode?: string | null;
            rateScheduleUuid?: string | null;
            /** Format: int32 */
            rateScheduleVersion?: number;
            ratedAmount?: number | null;
            /** Format: date-time */
            ratedAt?: string | null;
            ratedBy?: string | null;
            slices?: components["schemas"]["RatedTierSlice"][] | null;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            /** @enum {string|null} */
            tierModel?: "GRADUATED" | "VOLUME" | "STAIRSTEP" | null;
            totalQuantity?: number | null;
            traceDigest?: string | null;
        };
        RecordObligationRequest: {
            description?: string | null;
            /** Format: date */
            dueDate?: string | null;
            title?: string | null;
            type?: string | null;
        };
        RenewalAutomationSettingsDtosKickoffEligibilityRequest: {
            /** Format: date */
            asOfDate: string;
            hasOpenRenewalDraft?: boolean;
            /** Format: date */
            renewalDate: string;
        };
        RenewalAutomationSettingsDtosKickoffEligibilityResponse: {
            /** Format: date */
            asOfDate?: string | null;
            /** Format: int32 */
            autoKickoffLeadDays?: number;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: int32 */
            effectiveNoticePeriodDays?: number;
            eligible?: boolean;
            /** Format: date */
            renewalDate?: string | null;
            /** @enum {string|null} */
            status?: "OPT_IN_DISABLED" | "OUTSIDE_LEAD_WINDOW" | "DUPLICATE_OPEN_RENEWAL_NOOP" | "ELIGIBLE_FOR_DRAFT" | null;
            /** Format: date */
            windowOpenDate?: string | null;
        };
        RenewalAutomationSettingsDtosRenewalSettingsAuditDto: {
            actorId?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            eventType?: string | null;
            /** Format: uuid */
            id?: string | null;
            newStateJson?: string | null;
            previousStateJson?: string | null;
            reason?: string | null;
        };
        RenewalAutomationSettingsDtosRenewalSettingsDto: {
            autoKickoffEnabled?: boolean;
            /** Format: int32 */
            autoKickoffLeadDays?: number;
            autoRenewEnabled?: boolean;
            /** Format: uuid */
            contractId?: string | null;
            /** Format: int32 */
            effectiveNoticePeriodDays?: number;
            /** Format: int32 */
            noticePeriodDays?: number | null;
            persisted?: boolean;
            /** Format: date-time */
            updatedAt?: string | null;
        };
        RenewalAutomationSettingsDtosUpsertRenewalSettingsRequest: {
            autoKickoffEnabled: boolean;
            /** Format: int32 */
            autoKickoffLeadDays?: number | null;
            autoRenewEnabled: boolean;
            /** Format: int32 */
            noticePeriodDays?: number | null;
            reason?: string | null;
        };
        RenewalCandidateDto: {
            capApplied?: boolean;
            /** Format: uuid */
            contractId?: string | null;
            contractNumber?: string | null;
            currencyCode?: string | null;
            /** Format: date */
            currentEndDate?: string | null;
            /** Format: date */
            currentStartDate?: string | null;
            /** Format: uuid */
            customerAccountId?: string | null;
            customerExternalId?: string | null;
            floorApplied?: boolean;
            priorArr?: number | null;
            /** Format: date */
            proposedRenewalEndDate?: string | null;
            /** Format: date */
            proposedRenewalStartDate?: string | null;
            /** Format: int32 */
            proposedRenewalTermMonths?: number;
            /** Format: uuid */
            renewalPolicyId?: string | null;
            /** Format: int32 */
            renewalPolicyVersion?: number | null;
            upliftBasis?: string | null;
            upliftMode?: string | null;
            upliftPercentPoints?: number | null;
            upliftPrecedenceLevel?: string | null;
            upliftedArr?: number | null;
        };
        RenewalOpportunityDto: {
            capApplied?: boolean;
            /** Format: uuid */
            contractId?: string | null;
            contractNumber?: string | null;
            created?: boolean;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            currencyCode?: string | null;
            /** Format: date */
            currentEndDate?: string | null;
            /** Format: uuid */
            customerAccountId?: string | null;
            customerExternalId?: string | null;
            floorApplied?: boolean;
            /** Format: uuid */
            id?: string | null;
            priorArr?: number | null;
            /** Format: date */
            renewalEndDate?: string | null;
            /** Format: uuid */
            renewalPolicyId?: string | null;
            /** Format: int32 */
            renewalPolicyVersion?: number | null;
            /** Format: date */
            renewalStartDate?: string | null;
            /** Format: int32 */
            renewalTermMonths?: number;
            /** @enum {string|null} */
            status?: "OPEN" | "CLOSED" | "CANCELLED" | null;
            upliftBasis?: string | null;
            upliftMode?: string | null;
            upliftPercentPoints?: number | null;
            upliftPrecedenceLevel?: string | null;
            upliftedArr?: number | null;
        };
        RestructurePlanDtosPlannedRestructureUnit: {
            /** Format: int32 */
            dependencyOrder?: number;
            /** Format: int32 */
            dependsOnOrder?: number | null;
            /** Format: date */
            notBefore?: string | null;
            targetRef?: string | null;
            /** @enum {string|null} */
            unitKind?: "CREATE_SAAS_SUBSCRIPTION" | "END_MAINTENANCE" | "REVOKE_PERPETUAL_ENTITLEMENT" | null;
        };
        RestructurePlanDtosRestructureLineInput: {
            /** @enum {string|null} */
            action?: "ADD" | "TERMINATE" | null;
            /** Format: date */
            entitlementEndDate?: string | null;
            hybridMigrationLine?: boolean | null;
            productFamily?: string | null;
            quantity?: number | null;
            /** @enum {string|null} */
            quantitySemantics?: "DELTA" | "ABSOLUTE" | "REPLACE" | null;
            /** @enum {string|null} */
            role?: "MAINTENANCE" | "PERPETUAL_SURRENDER" | "SAAS_TARGET" | null;
            sourceLineRef?: string | null;
            targetProductExternalId?: string | null;
        };
        RestructurePlanDtosRestructurePlanRequest: {
            creditPolicyRef?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            hybridMigrationPair?: boolean | null;
            /** @enum {string|null} */
            intent?: "RENEW" | "AMEND" | "CANCEL" | "RESTRUCTURE" | "TRANSFER" | "SUSPEND" | "RESUME" | "TRUE_UP" | "CONVERT" | null;
            lines?: components["schemas"]["RestructurePlanDtosRestructureLineInput"][] | null;
            /** Format: uuid */
            priorAgreementId?: string | null;
        };
        RestructurePlanDtosRestructurePlanResponse: {
            creditPolicyRef?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** @enum {string|null} */
            intent?: "RENEW" | "AMEND" | "CANCEL" | "RESTRUCTURE" | "TRANSFER" | "SUSPEND" | "RESUME" | "TRUE_UP" | "CONVERT" | null;
            persisted?: boolean;
            /** Format: uuid */
            priorAgreementId?: string | null;
            priorContractNumber?: string | null;
            s4ExecutionHeld?: boolean;
            units?: components["schemas"]["RestructurePlanDtosPlannedRestructureUnit"][] | null;
        };
        RevisionView: {
            contentDigest?: string | null;
            inputsSnapshotRef?: string | null;
            /** Format: int32 */
            lifecycleChangeRevision?: number;
            /** Format: int32 */
            revisionNo?: number;
            /** @enum {string|null} */
            statusAtClose?: "OPEN" | "SUPERSEDED" | "EXECUTED" | "REJECTED" | "WITHDRAWN" | "EXPIRED" | null;
            /** Format: uuid */
            targetQuoteId?: string | null;
        };
        SendForSignatureRequest: {
            aggregateId?: string | null;
            aggregateType?: string | null;
            documentTitle?: string | null;
            signers?: components["schemas"]["SignerRequestDto"][] | null;
        };
        Settlement: {
            actor?: string | null;
            event?: components["schemas"]["SettlementSettlementReadyV1"] | null;
            /** Format: uuid */
            id?: string | null;
            input?: components["schemas"]["SettlementInput"] | null;
            result?: components["schemas"]["MinimumSpendResult"] | null;
            /** Format: uuid */
            tenant?: string | null;
        };
        SettlementInput: {
            agreement?: components["schemas"]["MinimumSpendAgreement"] | null;
            billedEvidenceRef?: string | null;
            charges?: components["schemas"]["MinimumSpendCharge"][] | null;
            newCredits?: components["schemas"]["MinimumSpendCredit"][] | null;
            /** Format: int32 */
            revision?: number;
            /** Format: uuid */
            supersedes?: string | null;
        };
        SettlementSettlementReadyV1: {
            agreementId?: string | null;
            /** Format: int32 */
            agreementVersion?: number;
            currency?: string | null;
            debitDelta?: number | null;
            /** Format: date */
            end?: string | null;
            /** Format: uuid */
            eventId?: string | null;
            paymentDelta?: number | null;
            priceReductionDelta?: number | null;
            /** Format: int32 */
            revision?: number;
            /** Format: date */
            start?: string | null;
            /** Format: uuid */
            supersedes?: string | null;
            /** Format: uuid */
            tenant?: string | null;
        };
        SignatureEnvelopeDto: {
            aggregateId?: string;
            aggregateType?: string;
            /** Format: date-time */
            completedAt?: string;
            /** Format: date-time */
            createdAt?: string;
            envelopeId?: string;
            /** Format: date-time */
            sentAt?: string;
            /** @enum {string} */
            status?: "DRAFT" | "SENT" | "VIEWED" | "COMPLETED" | "VOIDED" | "DECLINED" | "EXPIRED";
            /** Format: date-time */
            updatedAt?: string;
            voidReason?: string;
        };
        SignerRequestDto: {
            email?: string | null;
            name?: string | null;
            signerRef?: string | null;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
        };
        StubWebhookPayload: {
            deliveryId?: string | null;
            signers?: components["schemas"]["StubWebhookPayloadStubWebhookSigner"][] | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "SENT" | "VIEWED" | "COMPLETED" | "VOIDED" | "DECLINED" | "EXPIRED" | null;
        };
        StubWebhookPayloadStubWebhookSigner: {
            authenticationMethod?: string | null;
            email?: string | null;
            ipAddress?: string | null;
            name?: string | null;
            /** Format: date-time */
            signedAt?: string | null;
            signerRef?: string | null;
        };
        SubscriptionDto: {
            arr?: number;
            /** Format: uuid */
            contractId?: string;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currencyCode?: string;
            customerId?: string;
            /** Format: date */
            endDate?: string;
            erpSubscriptionId?: string;
            erpSyncStatus?: string;
            /** Format: int64 */
            id?: number;
            lines?: components["schemas"]["SubscriptionLineDto"][];
            mrr?: number;
            planName?: string;
            quoteId?: string;
            rampSchedule?: components["schemas"]["RampScheduleDto"];
            /** Format: date */
            renewalDate?: string;
            /** Format: date */
            startDate?: string;
            /** @enum {string} */
            status?: "PENDING" | "ACTIVE" | "SUSPENDED" | "CANCELLED" | "EXPIRED";
            subscriptionNumber?: string;
            /** Format: int32 */
            termMonths?: number;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            usageBand?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        SubscriptionLineDto: {
            acceptedLineUuid?: string | null;
            billingFrequency?: string | null;
            /** Format: uuid */
            contractLineId?: string | null;
            productExternalId?: string | null;
            productName?: string | null;
            quantity?: number | null;
        };
        SupersedeChainDto: {
            assetId?: string | null;
            direction?: string | null;
            predecessors?: components["schemas"]["SupersedeHopDto"][] | null;
            successors?: components["schemas"]["SupersedeHopDto"][] | null;
        };
        SupersedeHopDto: {
            assetId?: string | null;
            /** Format: int32 */
            distance?: number;
            /** Format: date */
            effectiveDate?: string | null;
        };
        TrueUpPolicyResolverPolicyFieldOverride: {
            /** @enum {string|null} */
            aggregation?: "PEAK" | "AVERAGE" | "SUM" | "P95" | "END_OF_PERIOD" | null;
            annualMaintenanceRate?: number | null;
            /** @enum {string|null} */
            backdatingRule?: "NONE" | "EFFECTIVE_DATE" | "PERIOD_START" | "FROM_FIRST_EXCEEDANCE" | "FROM_WINDOW_START" | null;
            listUnitRate?: number | null;
            /** Format: int32 */
            measurementWindowMonths?: number | null;
            overageMultiplier?: number | null;
            /** @enum {string|null} */
            overageRateMode?: "CONTRACTED" | "LIST" | "MULTIPLIER" | null;
            overageUnitRate?: number | null;
            packSize?: number | null;
            /** Format: uuid */
            policyId?: string | null;
            /** Format: int32 */
            policyVersion?: number;
            /** @enum {string|null} */
            pricingMode?: "EXCESS_ONLY" | "CLIFF" | null;
            /** @enum {string|null} */
            scope?: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT" | null;
            signedExceptionRef?: string | null;
            sourceRef?: string | null;
            tolerancePct?: number | null;
            /** @enum {string|null} */
            trueDownRule?: "NEVER" | "AT_RENEWAL" | "ALLOWED" | null;
            wholeUnitRounding?: boolean | null;
        };
        TrueUpPolicyRule: {
            /** @enum {string|null} */
            aggregation?: "PEAK" | "AVERAGE" | "SUM" | "P95" | "END_OF_PERIOD" | null;
            annualMaintenanceRate?: number | null;
            /** @enum {string|null} */
            backdatingRule?: "NONE" | "EFFECTIVE_DATE" | "PERIOD_START" | "FROM_FIRST_EXCEEDANCE" | "FROM_WINDOW_START" | null;
            listUnitRate?: number | null;
            /** Format: int32 */
            measurementWindowMonths?: number;
            overageMultiplier?: number | null;
            /** @enum {string|null} */
            overageRateMode?: "CONTRACTED" | "LIST" | "MULTIPLIER" | null;
            overageUnitRate?: number | null;
            packSize?: number | null;
            /** Format: uuid */
            policyId?: string | null;
            /** Format: int32 */
            policyVersion?: number;
            /** @enum {string|null} */
            scope?: "CLAUSE" | "LINE" | "AGREEMENT" | "ACCOUNT" | "DEFAULT" | null;
            tolerancePct?: number | null;
            /** @enum {string|null} */
            trueDownRule?: "NEVER" | "AT_RENEWAL" | "ALLOWED" | null;
            wholeUnitRounding?: boolean | null;
        };
        UpcomingRenewalsReport: {
            accountId?: string | null;
            /** Format: int32 */
            assetCount?: number;
            assets?: components["schemas"]["InstalledAssetDto"][] | null;
            /** Format: date */
            windowEnd?: string | null;
            /** Format: date */
            windowStart?: string | null;
        };
        UsageRecordDto: {
            contractId?: string | null;
            /** Format: uuid */
            id?: string | null;
            idempotencyKey?: string | null;
            /** Format: date-time */
            ingestedAt?: string | null;
            lateArrival?: boolean;
            metricCode?: string | null;
            payloadDigest?: string | null;
            quantity?: number | null;
            replayed?: boolean;
            sourceReference?: string | null;
            sourceSystem?: string | null;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            unitOfMeasure?: string | null;
            /** Format: date-time */
            windowEnd?: string | null;
            /** Format: date-time */
            windowStart?: string | null;
        };
        UsageSummaryDto: {
            /** Format: int32 */
            ingestedRecordCount?: number;
            metricCode?: string | null;
            ratedPeriods?: components["schemas"]["RatedUsagePeriodDto"][] | null;
            subscriptionId?: string | null;
            /** Format: uuid */
            tenantId?: string | null;
            totalIngestedQuantity?: number | null;
            trueUpAssessments?: components["schemas"]["CapacityTrueUpAssessmentDto"][] | null;
        };
        VerifiedTrueUpServiceAssessment: {
            amount?: number | null;
            difference?: number | null;
            /** Format: uuid */
            id?: string | null;
            packs?: number | null;
            peak?: number | null;
            /** Format: uuid */
            priorId?: string | null;
            rawExcess?: number | null;
            /** @enum {string|null} */
            state?: "REVIEW" | "CLOSED" | "FINALIZED" | "PROPOSED" | null;
            threshold?: number | null;
        };
        VersionBody: {
            /** Format: int32 */
            version?: number;
        };
        VoidEnvelopeRequest: {
            reason?: string | null;
        };
    };
    responses: never;
    parameters: never;
    requestBodies: never;
    headers: never;
    pathItems: never;
}
export type $defs = Record<string, never>;
export interface operations {
    AmendmentController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_open: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OpenRevision"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_accept: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_execute: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_approve: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentControllerApprovalBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_sendForSignature: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_submit: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AmendmentController_withdraw: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionBody"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    AssetController_list: {
        parameters: {
            query?: {
                accountId?: string;
                subscriptionId?: number;
                contractLineId?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListAssetDto"];
                };
            };
        };
    };
    AssetReportController_churn: {
        parameters: {
            query: {
                accountId: string;
                periodStart: string;
                periodEnd: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAssetChurnReport"];
                };
            };
        };
    };
    AssetReportController_upcomingRenewals: {
        parameters: {
            query: {
                accountId: string;
                windowStart?: string;
                windowEnd?: string;
                withinDays?: number;
                asOf?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseUpcomingRenewalsReport"];
                };
            };
        };
    };
    AssetQueryController_history: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                assetId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListAssetHistoryEntryDto"];
                };
            };
        };
    };
    AssetQueryController_supersedeChain: {
        parameters: {
            query?: {
                direction?: string;
            };
            header?: never;
            path: {
                assetId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSupersedeChainDto"];
                };
            };
        };
    };
    AssetController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAssetDto"];
                };
            };
        };
    };
    AmendmentHistoryBackfillController_apply: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["AmendmentHistoryBackfillDtosApplyRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentHistoryBackfillDtosApplyResult"];
                };
            };
        };
    };
    AmendmentHistoryBackfillController_compensate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentHistoryBackfillDtosCompensateResult"];
                };
            };
        };
    };
    AmendmentHistoryBackfillController_dryRun: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentHistoryBackfillDtosDryRunResult"];
                };
            };
        };
    };
    MigrationPhaseManifestController_checkCoexistence: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                subscriptionId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMigrationPhaseDtosCoexistenceCheckResponse"];
                };
            };
        };
    };
    MigrationPhaseManifestController_preview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MigrationPhaseDtosPhaseManifestPreviewRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMigrationPhaseDtosPhaseManifestPreviewResponse"];
                };
            };
        };
    };
    MigrationPhaseManifestController_validateExpansion: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MigrationPhaseDtosPhaseExpansionValidationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMigrationPhaseDtosPhaseExpansionValidationResponse"];
                };
            };
        };
    };
    AmendmentAdminApplyController_apply: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                amendmentId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["DocumentApplyControllerApplyPins"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDocumentApplyControllerApplyView"];
                };
            };
        };
    };
    CommitmentController_close: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ClosePeriod"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSettlement"];
                };
            };
        };
    };
    CommitmentController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                agreement: string;
                start: string;
                revision: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSettlement"];
                };
            };
        };
    };
    CoTermController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CoTermDtosCoTermEvaluationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCoTermDtosCoTermEvaluationResponse"];
                };
            };
        };
    };
    FulfillmentDecompositionController_decompose: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FulfillmentDecompositionDtosDecomposeFulfillmentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFulfillmentDecompositionDtosDecomposeFulfillmentResponse"];
                };
            };
        };
    };
    FulfillmentDecompositionController_listByDocument: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                documentId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListFulfillmentDecompositionDtosFulfillmentRequestView"];
                };
            };
        };
    };
    PerpetualLicenceSurrenderController_schedule: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LicenceSurrenderDtosScheduleSurrenderRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLicenceSurrenderDtosPerpetualLicenceSurrenderDto"];
                };
            };
        };
    };
    PerpetualLicenceSurrenderController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLicenceSurrenderDtosPerpetualLicenceSurrenderDto"];
                };
            };
        };
    };
    PerpetualLicenceSurrenderController_confirmRevocation: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LicenceSurrenderDtosConfirmRevocationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLicenceSurrenderDtosPerpetualLicenceSurrenderDto"];
                };
            };
        };
    };
    LifecycleDryRunController_preview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LifecycleDryRunDtosDryRunPreviewRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleDryRunDtosDryRunPreviewResponse"];
                };
            };
        };
    };
    LifecycleDryRunController_checkReversibility: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                documentId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleDryRunDtosReversibilityCheckResponse"];
                };
            };
        };
    };
    UsageIngestionController_listMeters: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListMeterDefinitionDto"];
                };
            };
        };
    };
    UsageIngestionController_createMeter: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateMeterDefinitionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterDefinitionDto"];
                };
            };
        };
    };
    OneTimeChargeController_validate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OneTimeChargeDtosValidateOneTimeChargeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOneTimeChargeDtosBillingChargeFieldContractDto"];
                };
            };
        };
    };
    RenewalOpportunityController_getRenewalCandidates: {
        parameters: {
            query?: {
                windowStart?: string;
                windowEnd?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListRenewalCandidateDto"];
                };
            };
        };
    };
    RestructurePlanController_plan: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RestructurePlanDtosRestructurePlanRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRestructurePlanDtosRestructurePlanResponse"];
                };
            };
        };
    };
    CapacityTrueUpA4Controller_getAssessment: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                assessmentId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCapacityTrueUpA4ModelsA4AssessmentRecord"];
                };
            };
        };
    };
    CapacityTrueUpA4Controller_submitCorrection: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                assessmentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CapacityTrueUpA4ModelsAuthorizedCorrectionCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCapacityTrueUpA4ModelsA4AssessmentRecord"];
                };
            };
        };
    };
    CapacityTrueUpA4Controller_listRevisions: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                assessmentId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListCapacityTrueUpA4ModelsA4AssessmentRecord"];
                };
            };
        };
    };
    CapacityTrueUpA4Controller_assessSnapshot: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                snapshotId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CapacityTrueUpA4ModelsAssessA4SnapshotCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCapacityTrueUpA4ModelsA4AssessmentRecord"];
                };
            };
        };
    };
    MeterProvenanceController_openDispute: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MeterProvenanceDtosOpenMeterDisputeRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosMeterReadingDisputeDto"];
                };
            };
        };
    };
    MeterProvenanceController_getReading: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                usageRecordId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosUsageReadingProvenanceDto"];
                };
            };
        };
    };
    MeterProvenanceController_attestReading: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                usageRecordId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MeterProvenanceDtosAttestReadingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosUsageReadingProvenanceDto"];
                };
            };
        };
    };
    MeterProvenanceController_correctReading: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                usageRecordId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MeterProvenanceDtosCorrectReadingRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosCorrectReadingResponse"];
                };
            };
        };
    };
    MeterProvenanceController_listDisputes: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                usageRecordId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListMeterProvenanceDtosMeterReadingDisputeDto"];
                };
            };
        };
    };
    MeterProvenanceController_createSnapshot: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MeterProvenanceDtosCreateSnapshotRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosTrueUpMeterSnapshotDto"];
                };
            };
        };
    };
    MeterProvenanceController_getSnapshot: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                snapshotId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosTrueUpMeterSnapshotDto"];
                };
            };
        };
    };
    MeterProvenanceController_freezeSnapshot: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                snapshotId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMeterProvenanceDtosTrueUpMeterSnapshotDto"];
                };
            };
        };
    };
    UsageRatingController_ratePeriod: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RateUsagePeriodRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRatedUsagePeriodDto"];
                };
            };
        };
    };
    UsageRatingController_getRatedPeriod: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRatedUsagePeriodDto"];
                };
            };
        };
    };
    UsageRatingController_getSummary: {
        parameters: {
            query?: {
                subscriptionId?: string;
                metricCode?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseUsageSummaryDto"];
                };
            };
        };
    };
    UsageRatingController_evaluateTrueUp: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["EvaluateTrueUpRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCapacityTrueUpAssessmentDto"];
                };
            };
        };
    };
    UsageRatingController_previewTrueUp: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["EvaluateTrueUpRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCapacityTrueUpPreviewDto"];
                };
            };
        };
    };
    UsageRatingController_assessSnapshot: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                snapshotId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/octet-stream": string;
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseVerifiedTrueUpServiceAssessment"];
                };
            };
        };
    };
    UsageIngestionController_listUsageRecords: {
        parameters: {
            query?: {
                subscriptionId?: string;
                metricCode?: string;
                from?: string;
                to?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListUsageRecordDto"];
                };
            };
        };
    };
    UsageIngestionController_ingest: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["IngestUsageRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseUsageRecordDto"];
                };
            };
        };
    };
    AmendmentController_listByContract: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
            };
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentPageView"];
                };
            };
        };
    };
    AmendmentController_create: {
        parameters: {
            query?: never;
            header: {
                "Idempotency-Key": string;
            };
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CreateAmendment"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentView"];
                };
            };
        };
    };
    PerpetualMaintenanceController_listLines: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListPerpetualMaintenanceDtosContractLineDto"];
                };
            };
        };
    };
    PerpetualMaintenanceController_registerLine: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PerpetualMaintenanceDtosRegisterLicensedLineRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePerpetualMaintenanceDtosContractLineDto"];
                };
            };
        };
    };
    PerpetualMaintenanceController_evaluateRenewalEligibility: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PerpetualMaintenanceDtosRenewalEligibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePerpetualMaintenanceDtosRenewalEligibilityResponse"];
                };
            };
        };
    };
    ObligationController_list: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListObligationDto"];
                };
            };
        };
    };
    ObligationController_record: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RecordObligationRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseObligationDto"];
                };
            };
        };
    };
    ContractVisibilityController_getOwnership: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractVisibilityDtosContractOwnershipDto"];
                };
            };
        };
    };
    ContractVisibilityController_transferOwnership: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContractVisibilityDtosTransferOwnerRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractVisibilityDtosContractOwnershipDto"];
                };
            };
        };
    };
    ContractPrecedenceController_getPrecedence: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractPrecedenceDtosContractPrecedenceStateDto"];
                };
            };
        };
    };
    ContractPrecedenceController_transferPrecedence: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContractPrecedenceDtosTransferPrecedenceRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractPrecedenceDtosTransferPrecedenceResponse"];
                };
            };
        };
    };
    RenewalOpportunityController_createRenewalOpportunity: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["CreateRenewalOpportunityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRenewalOpportunityDto"];
                };
            };
        };
    };
    RenewalAutomationSettingsController_getSettings: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRenewalAutomationSettingsDtosRenewalSettingsDto"];
                };
            };
        };
    };
    RenewalAutomationSettingsController_upsertSettings: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RenewalAutomationSettingsDtosUpsertRenewalSettingsRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRenewalAutomationSettingsDtosRenewalSettingsDto"];
                };
            };
        };
    };
    RenewalAutomationSettingsController_getAudit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListRenewalAutomationSettingsDtosRenewalSettingsAuditDto"];
                };
            };
        };
    };
    RenewalAutomationSettingsController_evaluateKickoffEligibility: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RenewalAutomationSettingsDtosKickoffEligibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRenewalAutomationSettingsDtosKickoffEligibilityResponse"];
                };
            };
        };
    };
    ContractVisibilityController_readAudit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractVisibilityDtosAuditVisibilityResponse"];
                };
            };
        };
    };
    ContractVisibilityController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contractId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContractVisibilityDtosEvaluateVisibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContractVisibilityDtosEvaluateVisibilityResponse"];
                };
            };
        };
    };
    LifecycleWorkQueueController_listQueue: {
        parameters: {
            query: {
                queue: "RENEWALS" | "AMENDMENTS";
                includeTerminal?: boolean;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleWorkQueueDtosWorkQueueListResponse"];
                };
            };
        };
    };
    LifecycleWorkQueueController_updateAssignment: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                documentId: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["LifecycleWorkQueueDtosUpdateQueueAssignmentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleWorkQueueDtosQueueAssignmentResponse"];
                };
            };
        };
    };
    ObligationController_fulfil: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                obligationId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseObligationDto"];
                };
            };
        };
    };
    SignatureEnvelopeController_sendForSignature: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SendForSignatureRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSignatureEnvelopeDto"];
                };
            };
        };
    };
    SignatureEnvelopeController_getEnvelopeStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                envelopeId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSignatureEnvelopeDto"];
                };
            };
        };
    };
    SignatureEnvelopeController_voidEnvelope: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                envelopeId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VoidEnvelopeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSignatureEnvelopeDto"];
                };
            };
        };
    };
    SignatureEnvelopeWebhookController_receiveStubProviderWebhook: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                envelopeId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["StubWebhookPayload"];
            };
        };
        responses: {
            /** @description Success */
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    SubscriptionController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePageSubscriptionDto"];
                };
            };
        };
    };
    RampScheduleController_byNumber: {
        parameters: {
            query?: {
                asOf?: string;
            };
            header?: never;
            path: {
                number: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRampScheduleDto"];
                };
            };
        };
    };
    SubscriptionController_getByCustomer: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                customerId: string;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListSubscriptionDto"];
                };
            };
        };
    };
    SubscriptionController_getByStatus: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                status: "PENDING" | "ACTIVE" | "SUSPENDED" | "CANCELLED" | "EXPIRED";
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListSubscriptionDto"];
                };
            };
        };
    };
    SubscriptionController_getById: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSubscriptionDto"];
                };
            };
        };
    };
    SubscriptionController_activate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSubscriptionDto"];
                };
            };
        };
    };
    SubscriptionController_cancel: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSubscriptionDto"];
                };
            };
        };
    };
    RampScheduleController_byId: {
        parameters: {
            query?: {
                asOf?: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRampScheduleDto"];
                };
            };
        };
    };
    SubscriptionController_renew: {
        parameters: {
            query: {
                newEndDate: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    SubscriptionController_suspend: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSubscriptionDto"];
                };
            };
        };
    };
}
type FlattenedDeepRequired<T> = {
    [K in keyof T]-?: FlattenedDeepRequired<T[K] extends unknown[] | undefined | null ? Extract<T[K], unknown[]>[number] : T[K]>;
};
type ReadonlyArray<T> = [
    Exclude<T, undefined>
] extends [
    unknown[]
] ? Readonly<Exclude<T, undefined>> : Readonly<Exclude<T, undefined>[]>;
export const pathsApiV1LifecycleChangesGetParametersQueryQueueValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/lifecycle-changes"]["get"]["parameters"]["query"]["queue"]> = ["RENEWALS", "AMENDMENTS"];
export const pathsApiV1SubscriptionsStatusStatusGetParametersPathStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/subscriptions/status/{status}"]["get"]["parameters"]["path"]["status"]> = ["PENDING", "ACTIVE", "SUSPENDED", "CANCELLED", "EXPIRED"];
export const createMeterDefinitionRequestMetricCategoryValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CreateMeterDefinitionRequest"]["metricCategory"]> = ["CORE", "PVU", "TB", "SESSION", "API_CALL", "OTHER"];
export const perpetualMaintenanceDtosRegisterLicensedLineRequestChargeTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PerpetualMaintenanceDtosRegisterLicensedLineRequest"]["chargeType"]> = ["RECURRING", "ONE_TIME", "USAGE"];
export const perpetualMaintenanceDtosRegisterLicensedLineRequestLicenseModelValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PerpetualMaintenanceDtosRegisterLicensedLineRequest"]["licenseModel"]> = ["PERPETUAL", "TERM_LICENSE", "MAINTENANCE", "SUBSCRIPTION"];
export const perpetualMaintenanceDtosRenewalEligibilityRequestActionValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PerpetualMaintenanceDtosRenewalEligibilityRequest"]["action"]> = ["RENEW", "REMOVE", "NO_CHANGE", "VERSION_DATE_REFRESH"];
export const signatureEnvelopeDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SignatureEnvelopeDto"]["status"]> = ["DRAFT", "SENT", "VIEWED", "COMPLETED", "VOIDED", "DECLINED", "EXPIRED"];
export const subscriptionDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SubscriptionDto"]["status"]> = ["PENDING", "ACTIVE", "SUSPENDED", "CANCELLED", "EXPIRED"];
