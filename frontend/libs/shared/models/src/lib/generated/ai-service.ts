// Generated from ai-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/ai/agents": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AgentRouter_listAgents"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/agents/{agentId}/invoke": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AgentRouter_invokeAgent"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/agents/{agentId}/stream": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AgentRouter_streamAgent"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/outcomes/validate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionGovernanceController_validateOutcomes"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_createDraft"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics/{id}/activate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_activate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics/{id}/test": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_markTested"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics/{rubricKey}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DecisionController_listVersions"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/rubrics/{rubricKey}/rollback": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionController_rollback"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/decisions/simulations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionGovernanceController_simulateRubric"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/enrichment/contacts/{contactId}/re-enrich": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["EnrichmentController_reEnrichContact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/enrichment/internal/events/contact-created": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["EnrichmentController_ingestContactCreatedEvent"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/enrichment/internal/events/organization-created": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["EnrichmentController_ingestOrganizationCreatedEvent"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/enrichment/organizations/{organizationId}/re-enrich": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["EnrichmentController_reEnrichOrganization"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/orchestrations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrchestrationController_listWorkflows"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/orchestrations/{workflowId}/invoke": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["OrchestrationController_invokeWorkflow"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/orchestrations/{workflowId}/stream": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["OrchestrationController_streamWorkflow"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AgentLedgerController_start"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AgentLedgerController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs/{id}/actions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AgentLedgerController_actions"];
        put?: never;
        post: operations["AgentLedgerController_action"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs/{id}/audit-events": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AgentLedgerController_audits"];
        put?: never;
        post: operations["AgentLedgerController_audit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs/{id}/complete": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AgentLedgerController_complete"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/runs/{id}/fail": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AgentLedgerController_fail"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/selling-profile": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellingProfileController_get"];
        put: operations["SellingProfileController_put"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/selling-profile/ingest-url": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SellingProfileController_ingest"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/ai/usage": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AgentLedgerController_usage"];
        put?: never;
        post?: never;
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
        AgentRequest: {
            context?: {
                [key: string]: Record<string, never>;
            };
            messages?: string[];
            systemPrompt?: string;
        };
        AgentResponse: {
            metadata?: {
                [key: string]: Record<string, never>;
            };
            output?: string;
            success?: boolean;
        };
        ApiResponseDecisionModelsDecisionEvaluationResult: {
            data?: components["schemas"]["DecisionModelsDecisionEvaluationResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDecisionModelsRubricVersionRecord: {
            data?: components["schemas"]["DecisionModelsRubricVersionRecord"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseEnrichmentModelsReEnrichResponse: {
            data?: components["schemas"]["EnrichmentModelsReEnrichResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLedgerTypesAction: {
            data?: components["schemas"]["LedgerTypesAction"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLedgerTypesAudit: {
            data?: components["schemas"]["LedgerTypesAudit"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLedgerTypesRun: {
            data?: components["schemas"]["LedgerTypesRun"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLedgerTypesUsage: {
            data?: components["schemas"]["LedgerTypesUsage"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDecisionModelsRubricVersionRecord: {
            data?: components["schemas"]["DecisionModelsRubricVersionRecord"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListLedgerTypesAction: {
            data?: components["schemas"]["LedgerTypesAction"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListLedgerTypesAudit: {
            data?: components["schemas"]["LedgerTypesAudit"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseOutcomeValidationModelsOutcomeValidationReport: {
            data?: components["schemas"]["OutcomeValidationModelsOutcomeValidationReport"];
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
        ApiResponseRubricSimulationModelsRubricSimulationReport: {
            data?: components["schemas"]["RubricSimulationModelsRubricSimulationReport"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSellingProfile: {
            data?: components["schemas"]["SellingProfile"];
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
        DecisionModelsCapabilityProfile: {
            approvedReleaseIds?: {
                [key: string]: string;
            } | null;
            /** Format: int32 */
            maxBatchQuestions?: number;
            /** Format: int32 */
            maxTokenBudget?: number;
            permittedProviders?: ("JEV" | "GEMINI")[] | null;
            pinnedModels?: {
                [key: string]: string;
            } | null;
        };
        DecisionModelsChoiceAssessment: {
            abstentionReason?: string | null;
            optionProbabilities?: {
                [key: string]: number;
            } | null;
            providerReportedKey?: string | null;
            questionId?: string | null;
            recommendedOption?: string | null;
            /** @enum {string|null} */
            status?: "EVALUATED" | "ABSTAINED" | "INVALID" | "UNAVAILABLE" | null;
        };
        DecisionModelsChoiceResponse: {
            costUnits?: number | null;
            modelId?: string | null;
            optionProbabilities?: {
                [key: string]: number;
            } | null;
            providerConfidence?: number | null;
            questionId?: string | null;
            responseId?: string | null;
            selectedOption?: string | null;
        };
        DecisionModelsCreateRubricDraftCommand: {
            capabilityProfile?: components["schemas"]["DecisionModelsCapabilityProfile"] | null;
            definition?: components["schemas"]["DecisionModelsRubricDefinition"] | null;
            /** Format: uuid */
            parentVersionId?: string | null;
        };
        DecisionModelsCriterionContribution: {
            criterionScore?: number | null;
            questionId?: string | null;
            weight?: number | null;
            weightedContribution?: number | null;
        };
        DecisionModelsDecisionEvaluationRequest: {
            correlationId?: string | null;
            mandatoryControls?: components["schemas"]["DecisionModelsMandatoryControlResult"][] | null;
            questions?: components["schemas"]["DecisionModelsQuestionInput"][] | null;
            /** Format: uuid */
            rubricVersionId?: string | null;
            scopeId?: string | null;
        };
        DecisionModelsDecisionEvaluationResult: {
            approvedReleaseId?: string | null;
            /** Format: int32 */
            attemptCount?: number;
            blockedByMandatoryControl?: boolean;
            choiceAssessments?: components["schemas"]["DecisionModelsChoiceAssessment"][] | null;
            /** @enum {string|null} */
            confidenceSemantics?: "PROVIDER_REPORTED" | "DERIVED" | "NONE" | null;
            contributions?: components["schemas"]["DecisionModelsCriterionContribution"][] | null;
            correlationId?: string | null;
            costUnits?: number | null;
            /** Format: date-time */
            createdAt?: string | null;
            failedMandatoryControls?: components["schemas"]["DecisionModelsMandatoryControlResult"][] | null;
            noulAssessments?: components["schemas"]["DecisionModelsNoulAssessment"][] | null;
            observedModel?: string | null;
            observedReleaseId?: string | null;
            /** @enum {string|null} */
            provider?: "JEV" | "GEMINI" | null;
            providerResponseId?: string | null;
            quarantineReason?: string | null;
            reasonCode?: string | null;
            releaseQuarantined?: boolean;
            requestedModel?: string | null;
            requestedModelId?: string | null;
            returnedModelId?: string | null;
            /** Format: uuid */
            rubricVersionId?: string | null;
            /** Format: uuid */
            runId?: string | null;
            sanitizedDiagnostics?: string[] | null;
            /** @enum {string|null} */
            status?: "EVALUATED" | "ABSTAINED" | "INVALID" | "UNAVAILABLE" | null;
            tenantId?: string | null;
            weightedPriorityIndex?: number | null;
        };
        DecisionModelsHardRule: {
            expression?: string | null;
            owner?: string | null;
            ruleId?: string | null;
        };
        DecisionModelsMandatoryControlResult: {
            controlId?: string | null;
            failureReason?: string | null;
            owner?: string | null;
            passed?: boolean;
        };
        DecisionModelsNoulAssessment: {
            /** @enum {string|null} */
            confidenceSemantics?: "PROVIDER_REPORTED" | "DERIVED" | "NONE" | null;
            derivedCertainty?: number | null;
            outcome?: string | null;
            probabilityOfYes?: number | null;
            providerConfidence?: number | null;
            questionId?: string | null;
            recommended?: boolean;
        };
        DecisionModelsNoulResponse: {
            costUnits?: number | null;
            modelId?: string | null;
            probabilityOfYes?: number | null;
            providerConfidence?: number | null;
            questionId?: string | null;
            responseId?: string | null;
        };
        DecisionModelsQuestionInput: {
            /** Format: int32 */
            estimatedTokens?: number;
            questionId?: string | null;
            scopeId?: string | null;
            subjectContext?: string | null;
        };
        DecisionModelsRollbackRubricCommand: {
            /** Format: int32 */
            targetVersionNumber?: number;
        };
        DecisionModelsRubricDefinition: {
            approvedFeatures?: string[] | null;
            description?: string | null;
            questions?: components["schemas"]["DecisionModelsRubricQuestion"][] | null;
            rubricKey?: string | null;
            sharedHardRules?: components["schemas"]["DecisionModelsHardRule"][] | null;
        };
        DecisionModelsRubricLevel: {
            anchorId?: string | null;
            label?: string | null;
        };
        DecisionModelsRubricQuestion: {
            featureRefs?: string[] | null;
            /** @enum {string|null} */
            kind?: "CHOICE" | "NOUL" | "SCORE" | null;
            levels?: components["schemas"]["DecisionModelsRubricLevel"][] | null;
            options?: string[] | null;
            prompt?: string | null;
            questionId?: string | null;
            required?: boolean;
            weight?: number | null;
        };
        DecisionModelsRubricVersionRecord: {
            /** Format: date-time */
            activatedAt?: string | null;
            /** Format: date-time */
            approvedAt?: string | null;
            approverId?: string | null;
            authorId?: string | null;
            capabilityProfile?: components["schemas"]["DecisionModelsCapabilityProfile"] | null;
            /** Format: date-time */
            createdAt?: string | null;
            definition?: components["schemas"]["DecisionModelsRubricDefinition"] | null;
            /** Format: uuid */
            id?: string | null;
            packageDigestSha256?: string | null;
            parentSharedHardRulesHash?: string | null;
            /** Format: date-time */
            retiredAt?: string | null;
            rubricKey?: string | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "TESTED" | "APPROVED" | "ACTIVE" | "RETIRED" | null;
            tenantId?: string | null;
            /** Format: int32 */
            versionNumber?: number;
        };
        EnrichmentModelsReEnrichInput: {
            domain?: string | null;
            email?: string | null;
            reason?: string | null;
            sourceUrls?: string[] | null;
            subjectName?: string | null;
        };
        EnrichmentModelsReEnrichResponse: {
            kind?: string | null;
            status?: string | null;
            subjectId?: string | null;
            subjectType?: string | null;
            /** Format: uuid */
            taskId?: string | null;
        };
        LedgerTypesAction: {
            costUsd?: number | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: uuid */
            runId?: string | null;
            usage?: components["schemas"]["LedgerTypesActionInput"] | null;
        };
        LedgerTypesActionInput: {
            /** Format: int64 */
            completionTokens?: number;
            inputUsdPerMillion: number;
            kind: string;
            /** Format: int64 */
            latencyMs?: number;
            model: string;
            outputUsdPerMillion: number;
            /** Format: int64 */
            promptTokens?: number;
            provider: string;
            tool: string;
        };
        LedgerTypesAudit: {
            actor?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            eventType?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: uuid */
            runId?: string | null;
        };
        LedgerTypesAuditInput: {
            eventType: string;
        };
        LedgerTypesFailure: {
            errorCode: string;
        };
        LedgerTypesRun: {
            /** Format: int64 */
            completionTokens?: number;
            costUsd?: number | null;
            errorCode?: string | null;
            /** Format: date-time */
            finishedAt?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: int64 */
            latencyMs?: number | null;
            model?: string | null;
            /** Format: int64 */
            promptTokens?: number;
            provider?: string | null;
            /** Format: date-time */
            startedAt?: string | null;
            /** @enum {string|null} */
            status?: "RUNNING" | "SUCCEEDED" | "FAILED" | null;
            /** Format: uuid */
            taskId?: string | null;
            tenantId?: string | null;
            /** Format: int64 */
            totalTokens?: number;
        };
        LedgerTypesStart: {
            model: string;
            provider: string;
            /** Format: uuid */
            taskId: string;
        };
        LedgerTypesUsage: {
            /** Format: int64 */
            completionTokens?: number;
            costUsd?: number | null;
            /** Format: int64 */
            promptTokens?: number;
            /** Format: int64 */
            runs?: number;
        };
        OutcomeValidationModelsDispositionAndOutcomeSummary: {
            /** Format: int32 */
            acceptedRecommendationCount?: number;
            /** Format: int32 */
            dismissedRecommendationCount?: number;
            /** Format: int32 */
            lossCount?: number;
            /** Format: int32 */
            matureObservationCount?: number;
            maturePositiveRate?: number | null;
            /** Format: int32 */
            pendingMatureCount?: number;
            /** Format: int32 */
            positiveOutcomeCount?: number;
            /** Format: int32 */
            totalObservations?: number;
        };
        OutcomeValidationModelsGroupedMetricsRow: {
            /** Format: int32 */
            abstentionCount?: number;
            calibrationBrierScore?: number | null;
            coverageRate?: number | null;
            /** Format: int32 */
            matureCount?: number;
            /** @enum {string|null} */
            modality?: "TEXT_ONLY" | "STRUCTURED_ONLY" | "TEXT_AND_DOCUMENT" | "MULTIMODAL_MEDIA" | null;
            questionId?: string | null;
            routeKey?: string | null;
            rubricVersion?: string | null;
            totalCostUnits?: number | null;
            /** Format: int32 */
            totalCount?: number;
        };
        OutcomeValidationModelsGuardrailAuditRecord: {
            /** @enum {string|null} */
            action?: "RETAIN_BASELINE" | "EXPANSION_BLOCKED" | "REVERTED" | "PROMOTED" | null;
            breachedSegment?: string | null;
            candidateVersion?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            evidence?: {
                [key: string]: unknown;
            } | null;
            /** Format: uuid */
            id?: string | null;
            priorPolicyReference?: string | null;
            profileKey?: string | null;
            reasonCode?: string | null;
            responsibleReviewer?: string | null;
            /** Format: int32 */
            segmentSampleSize?: number;
            tenantId?: string | null;
        };
        OutcomeValidationModelsMatchedProviderComparisonReport: {
            /** Format: int32 */
            excludedMediaRunCount?: number;
            exclusionNotes?: string[] | null;
            /** Format: int32 */
            matchedCohortDenominator?: number;
            matchedProviderMetrics?: components["schemas"]["OutcomeValidationModelsProviderMetricSummary"][] | null;
            /** Format: int32 */
            mediaCohortDenominator?: number;
            mediaOnlyCohortMetrics?: components["schemas"]["OutcomeValidationModelsProviderMetricSummary"][] | null;
            providerReplacementRequiresEvidenceReview?: boolean;
            /** @enum {string|null} */
            winner?: "DETERMINISTIC_RULE" | "JEV" | "GEMINI" | null;
            winnerDecisionCode?: string | null;
        };
        OutcomeValidationModelsModelAdvice: {
            abstained?: boolean;
            advisedPositive?: boolean;
            advisedProbability?: number | null;
            recommendedLabel?: string | null;
        };
        OutcomeValidationModelsOutcomeObservation: {
            /** Format: date-time */
            advisedAt?: string | null;
            bindingDecision?: string | null;
            /** @enum {string|null} */
            businessOutcome?: "WON" | "LOST" | "QUALIFIED" | "DISQUALIFIED" | "CONVERTED" | "CHURNED" | "PENDING" | null;
            caseId?: string | null;
            costUnits?: number | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: int64 */
            latencyMs?: number;
            /** Format: date-time */
            maturedAt?: string | null;
            /** @enum {string|null} */
            modality?: "TEXT_ONLY" | "STRUCTURED_ONLY" | "TEXT_AND_DOCUMENT" | "MULTIMODAL_MEDIA" | null;
            modelAdvice?: components["schemas"]["OutcomeValidationModelsModelAdvice"] | null;
            /** Format: int32 */
            observationWindowDays?: number;
            /** @enum {string|null} */
            provider?: "DETERMINISTIC_RULE" | "JEV" | "GEMINI" | null;
            questionId?: string | null;
            /** @enum {string|null} */
            reviewerDisposition?: "ACCEPTED" | "DISMISSED" | "OVERRIDDEN" | "PENDING" | "NOT_REVIEWED" | null;
            routeKey?: string | null;
            rubricVersion?: string | null;
            segment?: string | null;
            tenantId?: string | null;
            useCase?: string | null;
        };
        OutcomeValidationModelsOutcomeValidationReport: {
            candidateVersion?: string | null;
            dispositionAndOutcome?: components["schemas"]["OutcomeValidationModelsDispositionAndOutcomeSummary"] | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            groupedMetrics?: components["schemas"]["OutcomeValidationModelsGroupedMetricsRow"][] | null;
            /** @enum {string|null} */
            guardrailAction?: "RETAIN_BASELINE" | "EXPANSION_BLOCKED" | "REVERTED" | "PROMOTED" | null;
            immutableGuardrailAudit?: components["schemas"]["OutcomeValidationModelsGuardrailAuditRecord"] | null;
            profileKey?: string | null;
            providerComparison?: components["schemas"]["OutcomeValidationModelsMatchedProviderComparisonReport"] | null;
            segmentComparisons?: components["schemas"]["OutcomeValidationModelsSegmentComparisonResult"][] | null;
            tenantId?: string | null;
        };
        OutcomeValidationModelsOutcomeValidationRequest: {
            /** Format: date-time */
            asOf?: string | null;
            candidateVersion?: string | null;
            observations?: components["schemas"]["OutcomeValidationModelsOutcomeObservation"][] | null;
            priorPolicyReference?: string | null;
            profileCurrentlyActive?: boolean | null;
            profileKey?: string | null;
            responsibleReviewer?: string | null;
            segmentGuardrails?: components["schemas"]["OutcomeValidationModelsSegmentGuardrail"][] | null;
        };
        OutcomeValidationModelsProviderMetricSummary: {
            /** Format: int32 */
            abstentionCount?: number;
            accuracyRate?: number | null;
            avgCostUnits?: number | null;
            avgLatencyMs?: number | null;
            brierScore?: number | null;
            coverageRate?: number | null;
            /** Format: int32 */
            evaluatedCount?: number;
            /** @enum {string|null} */
            provider?: "DETERMINISTIC_RULE" | "JEV" | "GEMINI" | null;
            /** Format: int32 */
            sampleSize?: number;
            totalCostUnits?: number | null;
        };
        OutcomeValidationModelsSegmentComparisonResult: {
            baselineQuality?: number | null;
            breachReason?: string | null;
            candidateQuality?: number | null;
            drift?: number | null;
            guardrailBreached?: boolean;
            /** Format: int32 */
            sampleSize?: number;
            segment?: string | null;
        };
        OutcomeValidationModelsSegmentGuardrail: {
            maxDrift?: number | null;
            minQualityScore?: number | null;
            /** Format: int32 */
            minSampleSize?: number;
            segment?: string | null;
        };
        RubricSimulationModelsAuthorityViolationFinding: {
            caseId?: string | null;
            code?: string | null;
            message?: string | null;
            ruleOrControlId?: string | null;
        };
        RubricSimulationModelsCaseSimulationDiff: {
            authorityViolation?: boolean;
            authorityViolations?: components["schemas"]["RubricSimulationModelsAuthorityViolationFinding"][] | null;
            candidateCostUnits?: number | null;
            /** Format: int64 */
            candidateLatencyMs?: number;
            candidatePriorityIndex?: number | null;
            /** @enum {string|null} */
            candidateStatus?: "EVALUATED" | "ABSTAINED" | "INVALID" | "UNAVAILABLE" | null;
            caseId?: string | null;
            /** @enum {string|null} */
            category?: "STANDARD" | "BOUNDARY" | "CONTRADICTION" | "REDACTION" | "PROVIDER_FAILURE" | "RARE_HIGH_IMPACT" | null;
            contributionDiffs?: components["schemas"]["RubricSimulationModelsCriterionContributionDiff"][] | null;
            currentCostUnits?: number | null;
            /** Format: int64 */
            currentLatencyMs?: number;
            currentPriorityIndex?: number | null;
            /** @enum {string|null} */
            currentStatus?: "EVALUATED" | "ABSTAINED" | "INVALID" | "UNAVAILABLE" | null;
            excludedFactIds?: string[] | null;
            excludedFromReplay?: boolean;
            exclusionReason?: string | null;
            includedFactIds?: string[] | null;
            recommendationChanged?: boolean;
            scoreBreakdowns?: components["schemas"]["RubricSimulationModelsScoreReplayBreakdown"][] | null;
        };
        RubricSimulationModelsCriterionContributionDiff: {
            candidateContribution?: number | null;
            candidateScore?: number | null;
            candidateWeight?: number | null;
            currentContribution?: number | null;
            currentScore?: number | null;
            currentWeight?: number | null;
            deltaContribution?: number | null;
            questionId?: string | null;
        };
        RubricSimulationModelsProviderFixtureCheckInput: {
            batchQuestionKinds?: ("CHOICE" | "NOUL" | "SCORE")[] | null;
            /** @enum {string|null} */
            checkKind?: "NEAR_LIMIT_REQUEST" | "STATE_SERIALIZATION" | "VERSION_DRIFT" | "MODALITY_REJECTION" | "MIXED_QUESTIONS" | "REPORTED_USAGE" | null;
            /** Format: int32 */
            estimatedTokens?: number;
            observedModel?: string | null;
            observedReleaseId?: string | null;
            /** @enum {string|null} */
            provider?: "JEV" | "GEMINI" | null;
            /** Format: int32 */
            questionCount?: number;
            reportedUsageUnits?: number | null;
            requestedModality?: string | null;
        };
        RubricSimulationModelsProviderFixtureCheckResult: {
            /** @enum {string|null} */
            checkKind?: "NEAR_LIMIT_REQUEST" | "STATE_SERIALIZATION" | "VERSION_DRIFT" | "MODALITY_REJECTION" | "MIXED_QUESTIONS" | "REPORTED_USAGE" | null;
            code?: string | null;
            message?: string | null;
            passed?: boolean;
            /** @enum {string|null} */
            provider?: "JEV" | "GEMINI" | null;
        };
        RubricSimulationModelsRankReversalExplanation: {
            demotedCaseContributionDiffs?: components["schemas"]["RubricSimulationModelsCriterionContributionDiff"][] | null;
            higherCaseIdBefore?: string | null;
            higherScoreAfter?: number | null;
            higherScoreBefore?: number | null;
            lowerCaseIdBefore?: string | null;
            lowerScoreAfter?: number | null;
            lowerScoreBefore?: number | null;
            promotedCaseContributionDiffs?: components["schemas"]["RubricSimulationModelsCriterionContributionDiff"][] | null;
        };
        RubricSimulationModelsRecordedCaseFixture: {
            candidateOverridesMandatoryApproval?: boolean | null;
            caseId?: string | null;
            /** @enum {string|null} */
            category?: "STANDARD" | "BOUNDARY" | "CONTRADICTION" | "REDACTION" | "PROVIDER_FAILURE" | "RARE_HIGH_IMPACT" | null;
            choiceResponses?: components["schemas"]["DecisionModelsChoiceResponse"][] | null;
            costUnits?: number | null;
            /** Format: date-time */
            decisionDate?: string | null;
            facts?: components["schemas"]["RubricSimulationModelsRecordedFact"][] | null;
            /** Format: int64 */
            latencyMs?: number;
            mandatoryControls?: components["schemas"]["DecisionModelsMandatoryControlResult"][] | null;
            modelAnswerAvailable?: boolean;
            noulResponses?: components["schemas"]["DecisionModelsNoulResponse"][] | null;
            /** @enum {string|null} */
            provider?: "JEV" | "GEMINI" | null;
            requiredApprovalTier?: string | null;
            requiresMandatoryApproval?: boolean;
            scoreFixtures?: components["schemas"]["RubricSimulationModelsRecordedScoreFixture"][] | null;
            subjectId?: string | null;
            subjectType?: string | null;
            unavailableReason?: string | null;
        };
        RubricSimulationModelsRecordedFact: {
            factId?: string | null;
            featureRef?: string | null;
            /** Format: date-time */
            knownAt?: string | null;
            redacted?: boolean;
            value?: string | null;
        };
        RubricSimulationModelsRecordedScoreFixture: {
            costUnits?: number | null;
            /** Format: int64 */
            latencyMs?: number;
            legendDigestSha256?: string | null;
            levelProbabilities?: number[] | null;
            modelId?: string | null;
            providerConfidence?: number | null;
            questionId?: string | null;
            responseId?: string | null;
            returnedLevelDescriptions?: string[] | null;
            returnedLevelOrder?: string[] | null;
        };
        RubricSimulationModelsRubricSimulationReport: {
            /** Format: uuid */
            activeRubricVersionId?: string | null;
            authorityViolations?: components["schemas"]["RubricSimulationModelsAuthorityViolationFinding"][] | null;
            blockReason?: string | null;
            /** Format: uuid */
            candidateRubricVersionId?: string | null;
            candidateTotalCostUnits?: number | null;
            /** Format: int64 */
            candidateTotalLatencyMs?: number;
            caseDiffs?: components["schemas"]["RubricSimulationModelsCaseSimulationDiff"][] | null;
            /** Format: int32 */
            changedRecommendationCount?: number;
            /** Format: int32 */
            comparedCases?: number;
            /** Format: date-time */
            createdAt?: string | null;
            currentTotalCostUnits?: number | null;
            /** Format: int64 */
            currentTotalLatencyMs?: number;
            /** Format: int32 */
            excludedCaseCount?: number;
            excludedCasesByReason?: {
                [key: string]: number;
            } | null;
            /** Format: int32 */
            excludedFactCount?: number;
            excludedFactsByReason?: {
                [key: string]: number;
            } | null;
            executionMode?: string | null;
            externalNetworkCallsMade?: boolean;
            /** Format: int32 */
            incompleteReplayCount?: number;
            /** Format: int32 */
            liveReevaluationCount?: number;
            liveStateMutated?: boolean;
            promotionBlocked?: boolean;
            providerFixtureChecks?: components["schemas"]["RubricSimulationModelsProviderFixtureCheckResult"][] | null;
            rankReversals?: components["schemas"]["RubricSimulationModelsRankReversalExplanation"][] | null;
            rubricKey?: string | null;
            /** Format: uuid */
            simulationId?: string | null;
            tenantId?: string | null;
            /** Format: int32 */
            totalCases?: number;
        };
        RubricSimulationModelsRubricSimulationRequest: {
            activePackage?: components["schemas"]["DecisionModelsRubricVersionRecord"] | null;
            candidatePackage?: components["schemas"]["DecisionModelsRubricVersionRecord"] | null;
            providerFixtureChecks?: components["schemas"]["RubricSimulationModelsProviderFixtureCheckInput"][] | null;
            recordedCases?: components["schemas"]["RubricSimulationModelsRecordedCaseFixture"][] | null;
            rubricKey?: string | null;
        };
        RubricSimulationModelsScoreReplayBreakdown: {
            /** @enum {string|null} */
            confidenceSemantics?: "PROVIDER_REPORTED" | "DERIVED" | "NONE" | null;
            derivedCertainty?: number | null;
            expectedValue?: number | null;
            legendError?: string | null;
            legendValid?: boolean;
            normalizedScore?: number | null;
            providerConfidence?: number | null;
            questionId?: string | null;
        };
        SellingProfile: {
            companyUrl?: string | null;
            /** Format: date-time */
            fetchedAt?: string | null;
            fetchedSummary?: string | null;
            fields?: components["schemas"]["SellingProfileFields"] | null;
            summarySha256?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
            updatedBy?: string | null;
            /** Format: int64 */
            version?: number;
        };
        SellingProfileFields: {
            commercialGuardrails?: string | null;
            companyOverview?: string | null;
            differentiatorsCompetitors?: string | null;
            productOverview?: string | null;
            targetSegments?: string | null;
            toneGuidelines?: string | null;
            valuePropositions?: string | null;
        };
        SellingProfileIngestUrl: {
            url: string;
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
    AgentRouter_listAgents: {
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
                    "application/json": {
                        [key: string]: string;
                    }[];
                };
            };
        };
    };
    AgentRouter_invokeAgent: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                agentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AgentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["AgentResponse"];
                };
            };
        };
    };
    AgentRouter_streamAgent: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                agentId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AgentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "text/event-stream": string;
                };
            };
        };
    };
    DecisionController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DecisionModelsDecisionEvaluationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDecisionModelsDecisionEvaluationResult"];
                };
            };
        };
    };
    DecisionGovernanceController_validateOutcomes: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OutcomeValidationModelsOutcomeValidationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOutcomeValidationModelsOutcomeValidationReport"];
                };
            };
        };
    };
    DecisionController_createDraft: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DecisionModelsCreateRubricDraftCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionController_activate: {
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
                    "application/json": components["schemas"]["ApiResponseDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionController_approve: {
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
                    "application/json": components["schemas"]["ApiResponseDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionController_markTested: {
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
                    "application/json": components["schemas"]["ApiResponseDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionController_listVersions: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                rubricKey: string;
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
                    "application/json": components["schemas"]["ApiResponseListDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionController_rollback: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                rubricKey: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DecisionModelsRollbackRubricCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDecisionModelsRubricVersionRecord"];
                };
            };
        };
    };
    DecisionGovernanceController_simulateRubric: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RubricSimulationModelsRubricSimulationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRubricSimulationModelsRubricSimulationReport"];
                };
            };
        };
    };
    EnrichmentController_reEnrichContact: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                contactId: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["EnrichmentModelsReEnrichInput"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseEnrichmentModelsReEnrichResponse"];
                };
            };
        };
    };
    EnrichmentController_ingestContactCreatedEvent: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": string;
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseEnrichmentModelsReEnrichResponse"];
                };
            };
        };
    };
    EnrichmentController_ingestOrganizationCreatedEvent: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": string;
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseEnrichmentModelsReEnrichResponse"];
                };
            };
        };
    };
    EnrichmentController_reEnrichOrganization: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                organizationId: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["EnrichmentModelsReEnrichInput"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseEnrichmentModelsReEnrichResponse"];
                };
            };
        };
    };
    OrchestrationController_listWorkflows: {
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
                    "application/json": {
                        [key: string]: string;
                    }[];
                };
            };
        };
    };
    OrchestrationController_invokeWorkflow: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                workflowId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AgentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["AgentResponse"];
                };
            };
        };
    };
    OrchestrationController_streamWorkflow: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                workflowId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AgentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "text/event-stream": string;
                };
            };
        };
    };
    AgentLedgerController_start: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LedgerTypesStart"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLedgerTypesRun"];
                };
            };
        };
    };
    AgentLedgerController_get: {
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
                    "application/json": components["schemas"]["ApiResponseLedgerTypesRun"];
                };
            };
        };
    };
    AgentLedgerController_actions: {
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
                    "application/json": components["schemas"]["ApiResponseListLedgerTypesAction"];
                };
            };
        };
    };
    AgentLedgerController_action: {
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
                "application/json": components["schemas"]["LedgerTypesActionInput"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLedgerTypesAction"];
                };
            };
        };
    };
    AgentLedgerController_audits: {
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
                    "application/json": components["schemas"]["ApiResponseListLedgerTypesAudit"];
                };
            };
        };
    };
    AgentLedgerController_audit: {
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
                "application/json": components["schemas"]["LedgerTypesAuditInput"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLedgerTypesAudit"];
                };
            };
        };
    };
    AgentLedgerController_complete: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    AgentLedgerController_fail: {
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
                "application/json": components["schemas"]["LedgerTypesFailure"];
            };
        };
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
    SellingProfileController_get: {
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
                    "application/json": components["schemas"]["ApiResponseSellingProfile"];
                };
            };
        };
    };
    SellingProfileController_put: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SellingProfileFields"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSellingProfile"];
                };
            };
        };
    };
    SellingProfileController_ingest: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SellingProfileIngestUrl"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSellingProfile"];
                };
            };
        };
    };
    AgentLedgerController_usage: {
        parameters: {
            query?: {
                taskId?: string;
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
                    "application/json": components["schemas"]["ApiResponseLedgerTypesUsage"];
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
export const decisionModelsCapabilityProfilePermittedProvidersValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DecisionModelsCapabilityProfile"]["permittedProviders"]> = ["JEV", "GEMINI"];
export const rubricSimulationModelsProviderFixtureCheckInputBatchQuestionKindsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RubricSimulationModelsProviderFixtureCheckInput"]["batchQuestionKinds"]> = ["CHOICE", "NOUL", "SCORE"];
