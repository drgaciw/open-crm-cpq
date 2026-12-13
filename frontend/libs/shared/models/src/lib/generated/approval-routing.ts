// Generated from approval-routing.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/amendment-approvals/evaluate-and-submit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalController_evaluateAndSubmit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-approvals/quote/{quoteId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AmendmentApprovalController_listByQuoteId"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-approvals/supersede-pending": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalController_supersedePending"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-approvals/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-approvals/{id}/reject": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalController_reject"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/analytics/policy-compliance": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalAnalyticsController_getPolicyCompliance"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/analytics/sla-metrics": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalAnalyticsController_getSlaMetrics"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/decision-inbox": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DecisionInboxController_listCards"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/decision-inbox/{cardId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DecisionInboxController_getCard"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/decision-inbox/{cardId}/actions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DecisionInboxController_submitAction"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/inbox": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalMatrixController_inbox"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/internal/verify": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["InternalApprovalVerificationController_verify"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/matrices": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalMatrixController_define"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/matrices/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalMatrixController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/matrix-submissions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalMatrixController_submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/pending": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getPendingApprovals"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/pending/tier/{tier}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getPendingByTier"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/quote/{quoteId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getByQuoteId"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/quote/{quoteId}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getApprovalHistory"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}/comments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_addComment"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}/escalate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_escalate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getApprovalHistoryForCase"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/approvals/{id}/reject": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_reject"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-policies": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialPolicyController_list"];
        put?: never;
        post: operations["CommercialPolicyController_define"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-policies/applicable": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialPolicyController_findApplicable"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-policies/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommercialPolicyController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-policies/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialPolicyController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-policies/{id}/deprecate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommercialPolicyController_deprecate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/policy-exceptions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PolicyExceptionController_record"];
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
        AmendmentApprovalDtosAmendmentApprovalView: {
            approvalRef?: string | null;
            approvalTier?: string | null;
            /** @enum {string|null} */
            approvalType?: "DISCOUNT" | "MARGIN" | "TERMS" | "PRICING_EXCEPTION" | "CONTRACT_MODIFICATION" | "QUOTE" | "GOVERNANCE" | null;
            /** Format: date-time */
            approvedAt?: string | null;
            approverId?: string | null;
            breachTypes?: string | null;
            currencyCode?: string | null;
            decisionComment?: string | null;
            /** Format: int64 */
            id?: number | null;
            lineId?: string | null;
            quoteId?: string | null;
            quoteVersion?: string | null;
            reason?: string | null;
            /** Format: date-time */
            rejectedAt?: string | null;
            rejectionReason?: string | null;
            requesterId?: string | null;
            /** @enum {string|null} */
            status?: "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED" | "SUPERSEDED" | null;
            /** Format: date-time */
            submittedAt?: string | null;
            /** Format: date-time */
            supersededAt?: string | null;
            /** Format: int64 */
            supersededBy?: number | null;
            tenantId?: string | null;
        };
        AmendmentApprovalDtosDecisionRequest: {
            comment?: string | null;
            reason?: string | null;
        };
        AmendmentApprovalDtosEvaluateAndSubmitRequest: {
            actingUserId: string;
            arrDelta?: number | null;
            arrDeltaCheckRequested?: boolean | null;
            backdatingTriggered?: boolean | null;
            currencyCode?: string | null;
            financeThresholdAmount?: number | null;
            overrideTriggered?: boolean | null;
            quoteId: string;
            quoteTenantId: string;
            quoteVersion?: string | null;
            reason?: string | null;
        };
        AmendmentApprovalDtosEvaluateAndSubmitResponse: {
            /** Format: int64 */
            approvalId?: number | null;
            approvalRef?: string | null;
            approvalRequired?: boolean;
            approvalTier?: string | null;
            breachTypes?: string[] | null;
            /** @enum {string|null} */
            status?: "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED" | "SUPERSEDED" | null;
            /** Format: int32 */
            supersededCount?: number;
        };
        AmendmentApprovalDtosSupersedePendingRequest: {
            newRevisionRef: string;
            quoteId: string;
            quoteTenantId: string;
        };
        AmendmentApprovalDtosSupersedePendingResponse: {
            newRevisionRef?: string | null;
            quoteId?: string | null;
            /** Format: int32 */
            supersededCount?: number;
            supersededIds?: number[] | null;
        };
        ApiResponseAmendmentApprovalDtosAmendmentApprovalView: {
            data?: components["schemas"]["AmendmentApprovalDtosAmendmentApprovalView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentApprovalDtosEvaluateAndSubmitResponse: {
            data?: components["schemas"]["AmendmentApprovalDtosEvaluateAndSubmitResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentApprovalDtosSupersedePendingResponse: {
            data?: components["schemas"]["AmendmentApprovalDtosSupersedePendingResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseApprovalAnalyticsDtosSlaMetricsResponse: {
            data?: components["schemas"]["ApprovalAnalyticsDtosSlaMetricsResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseApprovalHistoryEntryDto: {
            data?: components["schemas"]["ApprovalHistoryEntryDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseApprovalMatrixDto: {
            data?: components["schemas"]["ApprovalMatrixDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseApprovalRefVerificationDto: {
            data?: components["schemas"]["ApprovalRefVerificationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseApprovalRequestDto: {
            data?: components["schemas"]["ApprovalRequestDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialPolicyDto: {
            data?: components["schemas"]["CommercialPolicyDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDecisionInboxModelsDecisionInboxActionResponse: {
            data?: components["schemas"]["DecisionInboxModelsDecisionInboxActionResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDecisionInboxModelsDecisionReviewCardView: {
            data?: components["schemas"]["DecisionInboxModelsDecisionReviewCardView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAmendmentApprovalDtosAmendmentApprovalView: {
            data?: components["schemas"]["AmendmentApprovalDtosAmendmentApprovalView"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListApprovalHistoryEntryDto: {
            data?: components["schemas"]["ApprovalHistoryEntryDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListApprovalRequestDto: {
            data?: components["schemas"]["ApprovalRequestDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListCommercialPolicyDto: {
            data?: components["schemas"]["CommercialPolicyDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDecisionInboxModelsDecisionReviewCardView: {
            data?: components["schemas"]["DecisionInboxModelsDecisionReviewCardView"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageCommercialPolicyDto: {
            data?: components["schemas"]["PageCommercialPolicyDto"];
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
        ApiResponsePolicyExceptionDto: {
            data?: components["schemas"]["PolicyExceptionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteEvaluationDto: {
            data?: components["schemas"]["QuoteEvaluationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApprovalAnalyticsDtosSlaMetricsResponse: {
            /** Format: int64 */
            approvedCount?: number;
            averageTurnaroundHours?: number | null;
            byTier?: components["schemas"]["ApprovalAnalyticsDtosTierSlaBreakdown"][] | null;
            /** Format: int64 */
            decidedCount?: number;
            /** Format: int64 */
            escalatedCount?: number;
            escalationRate?: number | null;
            /** Format: date-time */
            from?: string | null;
            p50TurnaroundHours?: number | null;
            p95TurnaroundHours?: number | null;
            /** Format: int64 */
            pendingCount?: number;
            /** Format: int64 */
            rejectedCount?: number;
            slaBreachRate?: number | null;
            /** Format: int64 */
            slaBreachedCount?: number;
            /** Format: int64 */
            slaMetCount?: number;
            /** Format: int64 */
            slaTrackedCount?: number;
            statusFilter?: string | null;
            tenantId?: string | null;
            tierFilter?: string | null;
            /** Format: date-time */
            to?: string | null;
            /** Format: int64 */
            totalRequests?: number;
        };
        ApprovalAnalyticsDtosTierSlaBreakdown: {
            averageTurnaroundHours?: number | null;
            /** Format: int64 */
            decidedCount?: number;
            /** Format: int64 */
            escalatedCount?: number;
            /** Format: int64 */
            escalatedFromCount?: number;
            slaBreachRate?: number | null;
            /** Format: int64 */
            slaBreachedCount?: number;
            /** Format: int64 */
            slaMetCount?: number;
            /** Format: int64 */
            slaTrackedCount?: number;
            tier?: string | null;
            /** Format: int64 */
            totalRequests?: number;
        };
        ApprovalCommentRequest: {
            body: string;
            /** Format: int64 */
            parentCommentId?: number | null;
            /** Format: int64 */
            quoteVersion?: number | null;
        };
        ApprovalHistoryEntryDto: {
            actorId?: string;
            /** Format: int64 */
            approvalId?: number;
            body?: string;
            /** Format: int64 */
            commentId?: number;
            eventName?: string;
            fromTier?: string;
            /** Format: int64 */
            id?: number;
            /** @enum {string} */
            kind?: "GRANTED" | "REJECTED" | "ESCALATED" | "COMMENT";
            /** Format: date-time */
            occurredAt?: string;
            /** Format: int64 */
            parentCommentId?: number;
            quoteId?: string;
            /** Format: int64 */
            quoteVersion?: number;
            toTier?: string;
        };
        ApprovalMatrixDto: {
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** Format: int32 */
            matrixVersion?: number | null;
            name?: string | null;
            rules?: components["schemas"]["MatrixRuleDto"][] | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "DEPRECATED" | null;
            steps?: components["schemas"]["MatrixStepDto"][] | null;
            /** Format: int64 */
            supersedesMatrixId?: number | null;
            tenantId?: string | null;
            uuid?: string | null;
        };
        ApprovalRefVerificationDto: {
            /** Format: int64 */
            approvalId?: number | null;
            /** @enum {string|null} */
            approvalStatus?: "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED" | "SUPERSEDED" | null;
            /** @enum {string|null} */
            status?: "VALID_APPROVED" | "NOT_FOUND" | "TENANT_MISMATCH" | "NOT_APPROVED" | "SUPERSEDED" | "WRONG_TYPE" | "QUOTE_MISMATCH" | "BINDING_MISMATCH" | null;
            tenantId?: string | null;
            valid?: boolean;
        };
        ApprovalRequestDto: {
            approvalTier?: string;
            /** @enum {string} */
            approvalType?: "DISCOUNT" | "MARGIN" | "TERMS" | "PRICING_EXCEPTION" | "CONTRACT_MODIFICATION" | "QUOTE" | "GOVERNANCE";
            /** Format: date-time */
            approvedAt?: string;
            approverId?: string;
            breachTypes?: string;
            calculationDigest?: string;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currencyCode?: string;
            decisionComment?: string;
            /** Format: date-time */
            escalatedAt?: string;
            escalatedFromTier?: string;
            escalationPath?: string;
            evaluatedPeriodsJson?: string;
            /** Format: int32 */
            governingPeriod?: number;
            /** Format: int64 */
            id?: number;
            lifecycleRevision?: string;
            lineId?: string;
            marginDelta?: number;
            /** Format: int64 */
            matrixId?: number;
            /** Format: int32 */
            matrixVersion?: number;
            policyVersion?: string;
            pricingFingerprint?: string;
            quoteId?: string;
            quoteVersion?: string;
            reason?: string;
            /** Format: date-time */
            rejectedAt?: string;
            rejectionReason?: string;
            requestedDiscount?: number;
            requesterId?: string;
            /** Format: int32 */
            routingStep?: number;
            /** Format: date-time */
            slaDeadline?: string;
            /** @enum {string} */
            status?: "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED" | "SUPERSEDED";
            /** @enum {string} */
            stepMode?: "SERIAL" | "PARALLEL";
            /** Format: date-time */
            submittedAt?: string;
            /** Format: date-time */
            supersededAt?: string;
            /** Format: int64 */
            supersededBy?: number;
            tenantId?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        ApprovalSubmitRequest: {
            actingAccountId?: string | null;
            actingUserId: string;
            currencyCode?: string | null;
            escalationPath?: string | null;
            /** Format: int32 */
            governingPeriod?: number | null;
            lineId?: string | null;
            marginDelta?: number | null;
            pricingFingerprint?: string | null;
            quoteId: string;
            quoteTenantId: string;
            reason?: string | null;
            requestedDiscount?: number | null;
            /** Format: date-time */
            slaDeadline?: string | null;
            /** @enum {string} */
            tier: "DEAL_DESK" | "SALES_VP" | "CFO";
        };
        CommercialPolicyCreateRequest: {
            description?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: date */
            expirationDate?: string | null;
            name: string;
            productFamily?: string | null;
            region?: string | null;
            segment?: string | null;
            /** Format: int64 */
            supersedesPolicyId?: number | null;
            thresholds: components["schemas"]["PolicyThresholdRequest"][];
        };
        CommercialPolicyDto: {
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            description?: string;
            /** Format: date */
            effectiveDate?: string;
            /** Format: date */
            expirationDate?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            /** Format: int32 */
            policyVersion?: number;
            productFamily?: string;
            region?: string;
            segment?: string;
            /** @enum {string} */
            status?: "ACTIVE" | "DEPRECATED";
            /** Format: int64 */
            supersedesId?: number;
            thresholds?: components["schemas"]["PolicyThresholdDto"][];
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        DecisionInboxModelsAuthorizedCitationView: {
            citationId?: string | null;
            documentRef?: string | null;
            excerpt?: string | null;
            title?: string | null;
            url?: string | null;
        };
        DecisionInboxModelsBusinessRuleResultView: {
            reasonCodes?: string[] | null;
            requiredTier?: string | null;
            verdict?: string | null;
        };
        DecisionInboxModelsDecisionInboxActionResponse: {
            /** @enum {string|null} */
            action?: "REQUEST_EVIDENCE" | "ACKNOWLEDGE" | "DISMISS" | "PROPOSE_DRAFT" | null;
            approvalCreated?: boolean;
            /** Format: uuid */
            cardId?: string | null;
            commercialMutationCreated?: boolean;
            dismissalReasonCode?: string | null;
            /** Format: uuid */
            dispositionId?: string | null;
            duplicateReplay?: boolean;
            externalCommunicationSent?: boolean;
            /** Format: date-time */
            recordedAt?: string | null;
            routedOwningService?: string | null;
            /** Format: int32 */
            subjectRevision?: number;
            /** Format: uuid */
            telemetryId?: string | null;
        };
        DecisionInboxModelsDecisionReviewCardView: {
            alternatives?: string[] | null;
            authorizedEvidence?: components["schemas"]["DecisionInboxModelsAuthorizedCitationView"][] | null;
            businessRuleResult?: components["schemas"]["DecisionInboxModelsBusinessRuleResultView"] | null;
            /** Format: uuid */
            cardId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            decisionQuestion?: string | null;
            /** Format: date-time */
            expiresAt?: string | null;
            missingInformation?: string[] | null;
            modelAdvice?: components["schemas"]["DecisionInboxModelsModelAdviceView"] | null;
            permittedActions?: ("REQUEST_EVIDENCE" | "ACKNOWLEDGE" | "DISMISS" | "PROPOSE_DRAFT")[] | null;
            /** Format: int32 */
            redactedEvidenceCount?: number;
            revisionDiff?: components["schemas"]["DecisionInboxModelsRevisionDiffEntry"][] | null;
            /** @enum {string|null} */
            status?: "OPEN" | "STALE" | "ACTIONED" | "DISMISSED" | "EXPIRED" | null;
            subjectId?: string | null;
            /** Format: int32 */
            subjectRevision?: number;
            subjectType?: string | null;
            tenantId?: string | null;
        };
        DecisionInboxModelsModelAdviceView: {
            advisoryEvaluationId?: string | null;
            approvedActionLabel?: string | null;
            autoInvoked?: boolean;
            confidence?: number | null;
            modelId?: string | null;
            recommendedActionId?: string | null;
        };
        DecisionInboxModelsRevisionDiffEntry: {
            currentValue?: string | null;
            field?: string | null;
            previousValue?: string | null;
        };
        DecisionInboxModelsSubmitDecisionInboxActionRequest: {
            action?: string | null;
            comment?: string | null;
            dismissalReasonCode?: string | null;
            /** Format: int32 */
            expectedSubjectRevision?: number;
            idempotencyKey?: string | null;
        };
        DefineApprovalMatrixRequest: {
            name: string;
            rules: components["schemas"]["MatrixRuleRequest"][];
            /** Format: int64 */
            supersedesMatrixId?: number | null;
        };
        MatrixRuleDto: {
            amountMax?: number | null;
            amountMin?: number | null;
            /** @enum {string|null} */
            approverRole?: "DEAL_DESK" | "SALES_VP" | "CFO" | null;
            breachType?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** @enum {string|null} */
            stepMode?: "SERIAL" | "PARALLEL" | null;
            /** Format: int32 */
            stepOrder?: number | null;
        };
        MatrixRuleRequest: {
            amountMax?: number | null;
            amountMin?: number | null;
            /** @enum {string} */
            approverRole: "DEAL_DESK" | "SALES_VP" | "CFO";
            /** @enum {string} */
            breachType: "DISCOUNT_PERCENT" | "MARGIN_FLOOR" | "TERM_MONTHS" | "NON_STANDARD_CLAUSE";
            /** @enum {string} */
            stepMode: "SERIAL" | "PARALLEL";
            /** Format: int32 */
            stepOrder: number;
        };
        MatrixStepDto: {
            maxAmountExclusive?: number | null;
            minAmountInclusive?: number | null;
            /** @enum {string|null} */
            mode?: "SERIAL" | "PARALLEL" | null;
            roles?: ("DEAL_DESK" | "SALES_VP" | "CFO")[] | null;
            /** Format: int32 */
            sequence?: number | null;
        };
        PageCommercialPolicyDto: {
            content?: components["schemas"]["CommercialPolicyDto"][];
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
        PeriodPolicyFacts: {
            absoluteFloorPrice?: number | null;
            amount?: number | null;
            clauseCodes?: string[] | null;
            discountPercent?: number | null;
            marginPercent?: number | null;
            netUnitPrice?: number | null;
            periodId?: string | null;
            /** Format: int32 */
            termMonths?: number | null;
        };
        PolicyBreachDto: {
            actual?: string | null;
            limit?: string | null;
            periodId?: string | null;
            /** Format: int64 */
            policyId?: number | null;
            /** Format: int32 */
            policyVersion?: number | null;
            reasonCode?: string | null;
            /** @enum {string|null} */
            thresholdType?: "DISCOUNT_PERCENT" | "MARGIN_FLOOR" | "TERM_MONTHS" | "NON_STANDARD_CLAUSE" | null;
        };
        PolicyBreachRequest: {
            actual?: number | null;
            amount: number;
            breachType: string;
            clauseCode?: string | null;
            limit?: number | null;
        };
        PolicyExceptionDto: {
            /** Format: date-time */
            expiresAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            justification?: string | null;
            /** Format: int64 */
            policyId?: number | null;
            quoteId?: string | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            recordedBy?: string | null;
        };
        PolicyThresholdDto: {
            clauseCode?: string;
            description?: string;
            /** Format: int64 */
            id?: number;
            limitValue?: number;
            /** @enum {string} */
            thresholdType?: "DISCOUNT_PERCENT" | "MARGIN_FLOOR" | "TERM_MONTHS" | "NON_STANDARD_CLAUSE";
        };
        PolicyThresholdRequest: {
            clauseCode?: string | null;
            description?: string | null;
            limitValue?: number | null;
            /** @enum {string} */
            thresholdType: "DISCOUNT_PERCENT" | "MARGIN_FLOOR" | "TERM_MONTHS" | "NON_STANDARD_CLAUSE";
        };
        QuoteEvaluationDto: {
            breaches?: components["schemas"]["PolicyBreachDto"][] | null;
            quoteId?: string | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            requiresSecondApprover?: boolean;
            /** @enum {string|null} */
            verdict?: "PASS" | "REQUIRES_APPROVAL" | "BLOCKED" | null;
            waivedBreaches?: components["schemas"]["PolicyBreachDto"][] | null;
        };
        QuoteEvaluationRequest: {
            /** Format: date */
            asOf?: string | null;
            clauseCodes?: string[] | null;
            discountPercent?: number | null;
            marginPercent?: number | null;
            periods?: components["schemas"]["PeriodPolicyFacts"][] | null;
            productFamily?: string | null;
            quoteId: string;
            /** Format: int64 */
            quoteVersion: number;
            region?: string | null;
            segment?: string | null;
            tenantId?: string | null;
            /** Format: int32 */
            termMonths?: number | null;
        };
        RecordPolicyExceptionRequest: {
            /** Format: date-time */
            expiresAt: string;
            justification: string;
            /** Format: int64 */
            policyId: number;
            quoteId: string;
            /** Format: int64 */
            quoteVersion: number;
            tenantId?: string | null;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
        };
        SubmitForApprovalRequest: {
            actingUserId: string;
            breaches?: components["schemas"]["PolicyBreachRequest"][] | null;
            calculationDigest?: string | null;
            evaluatedPeriodsJson?: string | null;
            lifecycleRevision?: string | null;
            /** Format: int64 */
            matrixId?: number | null;
            /** Format: int32 */
            matrixVersion?: number | null;
            policyVersion?: string | null;
            quoteAccountId?: string | null;
            quoteId: string;
            quoteTenantId: string;
            quoteVersion: string;
            /** @enum {string} */
            verdict: "PASS" | "REQUIRES_APPROVAL" | "BLOCKED";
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
    AmendmentApprovalController_evaluateAndSubmit: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentApprovalDtosEvaluateAndSubmitRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentApprovalDtosEvaluateAndSubmitResponse"];
                };
            };
        };
    };
    AmendmentApprovalController_listByQuoteId: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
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
                    "application/json": components["schemas"]["ApiResponseListAmendmentApprovalDtosAmendmentApprovalView"];
                };
            };
        };
    };
    AmendmentApprovalController_supersedePending: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentApprovalDtosSupersedePendingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentApprovalDtosSupersedePendingResponse"];
                };
            };
        };
    };
    AmendmentApprovalController_approve: {
        parameters: {
            query?: {
                actingUserId?: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["AmendmentApprovalDtosDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentApprovalDtosAmendmentApprovalView"];
                };
            };
        };
    };
    AmendmentApprovalController_reject: {
        parameters: {
            query?: {
                actingUserId?: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["AmendmentApprovalDtosDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentApprovalDtosAmendmentApprovalView"];
                };
            };
        };
    };
    ApprovalController_submit: {
        parameters: {
            query?: never;
            header?: {
                "Idempotency-Key"?: string;
            };
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ApprovalSubmitRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalAnalyticsController_getPolicyCompliance: {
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
                    "application/json": Record<string, never>;
                };
            };
        };
    };
    ApprovalAnalyticsController_getSlaMetrics: {
        parameters: {
            query?: {
                from?: string;
                to?: string;
                tier?: string;
                status?: string;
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
                    "application/json": components["schemas"]["ApiResponseApprovalAnalyticsDtosSlaMetricsResponse"];
                };
            };
        };
    };
    DecisionInboxController_listCards: {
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
                    "application/json": components["schemas"]["ApiResponseListDecisionInboxModelsDecisionReviewCardView"];
                };
            };
        };
    };
    DecisionInboxController_getCard: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                cardId: string;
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
                    "application/json": components["schemas"]["ApiResponseDecisionInboxModelsDecisionReviewCardView"];
                };
            };
        };
    };
    DecisionInboxController_submitAction: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                cardId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DecisionInboxModelsSubmitDecisionInboxActionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDecisionInboxModelsDecisionInboxActionResponse"];
                };
            };
        };
    };
    ApprovalMatrixController_inbox: {
        parameters: {
            query?: {
                tier?: string;
                tenantId?: string;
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
                    "application/json": components["schemas"]["ApiResponseListApprovalRequestDto"];
                };
            };
        };
    };
    InternalApprovalVerificationController_verify: {
        parameters: {
            query?: {
                ref?: string;
                tenantId?: string;
                type?: string;
                quoteId?: string[];
                accountId?: string;
                quoteVersion?: string;
                revision?: string;
                lifecycleRevision?: string;
                policyVersion?: string;
                calculationDigest?: string;
                pricingDigest?: string;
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
                    "application/json": components["schemas"]["ApiResponseApprovalRefVerificationDto"];
                };
            };
        };
    };
    ApprovalMatrixController_define: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DefineApprovalMatrixRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseApprovalMatrixDto"];
                };
            };
        };
    };
    ApprovalMatrixController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseApprovalMatrixDto"];
                };
            };
        };
    };
    ApprovalMatrixController_submit: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SubmitForApprovalRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_getPendingApprovals: {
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
                    "application/json": components["schemas"]["ApiResponseListApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_getPendingByTier: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                tier: string;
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
                    "application/json": components["schemas"]["ApiResponseListApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_getByQuoteId: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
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
                    "application/json": components["schemas"]["ApiResponseListApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_getApprovalHistory: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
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
                    "application/json": components["schemas"]["ApiResponseListApprovalHistoryEntryDto"];
                };
            };
        };
    };
    ApprovalController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_approve: {
        parameters: {
            query?: {
                comment?: string;
                quoteVersion?: number;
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
                    "application/json": components["schemas"]["ApiResponseApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_addComment: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ApprovalCommentRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseApprovalHistoryEntryDto"];
                };
            };
        };
    };
    ApprovalController_escalate: {
        parameters: {
            query?: {
                quoteVersion?: number;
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
                    "application/json": components["schemas"]["ApiResponseApprovalRequestDto"];
                };
            };
        };
    };
    ApprovalController_getApprovalHistoryForCase: {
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
                    "application/json": components["schemas"]["ApiResponseListApprovalHistoryEntryDto"];
                };
            };
        };
    };
    ApprovalController_reject: {
        parameters: {
            query: {
                reason: string;
                quoteVersion?: number;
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
                    "application/json": components["schemas"]["ApiResponseApprovalRequestDto"];
                };
            };
        };
    };
    CommercialPolicyController_list: {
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
                    "application/json": components["schemas"]["ApiResponsePageCommercialPolicyDto"];
                };
            };
        };
    };
    CommercialPolicyController_define: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialPolicyCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialPolicyDto"];
                };
            };
        };
    };
    CommercialPolicyController_findApplicable: {
        parameters: {
            query?: {
                segment?: string;
                productFamily?: string;
                region?: string;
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
                    "application/json": components["schemas"]["ApiResponseListCommercialPolicyDto"];
                };
            };
        };
    };
    CommercialPolicyController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["QuoteEvaluationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteEvaluationDto"];
                };
            };
        };
    };
    CommercialPolicyController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseCommercialPolicyDto"];
                };
            };
        };
    };
    CommercialPolicyController_deprecate: {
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
                    "application/json": components["schemas"]["ApiResponseCommercialPolicyDto"];
                };
            };
        };
    };
    PolicyExceptionController_record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RecordPolicyExceptionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePolicyExceptionDto"];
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
export const approvalHistoryEntryDtoKindValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalHistoryEntryDto"]["kind"]> = ["GRANTED", "REJECTED", "ESCALATED", "COMMENT"];
export const approvalRequestDtoApprovalTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalRequestDto"]["approvalType"]> = ["DISCOUNT", "MARGIN", "TERMS", "PRICING_EXCEPTION", "CONTRACT_MODIFICATION", "QUOTE", "GOVERNANCE"];
export const approvalRequestDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalRequestDto"]["status"]> = ["PENDING", "APPROVED", "REJECTED", "CANCELLED", "SUPERSEDED"];
export const approvalRequestDtoStepModeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalRequestDto"]["stepMode"]> = ["SERIAL", "PARALLEL"];
export const approvalSubmitRequestTierValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalSubmitRequest"]["tier"]> = ["DEAL_DESK", "SALES_VP", "CFO"];
export const commercialPolicyDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["CommercialPolicyDto"]["status"]> = ["ACTIVE", "DEPRECATED"];
export const decisionInboxModelsDecisionReviewCardViewPermittedActionsValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DecisionInboxModelsDecisionReviewCardView"]["permittedActions"]> = ["REQUEST_EVIDENCE", "ACKNOWLEDGE", "DISMISS", "PROPOSE_DRAFT"];
export const matrixRuleRequestApproverRoleValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["MatrixRuleRequest"]["approverRole"]> = ["DEAL_DESK", "SALES_VP", "CFO"];
export const matrixRuleRequestBreachTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["MatrixRuleRequest"]["breachType"]> = ["DISCOUNT_PERCENT", "MARGIN_FLOOR", "TERM_MONTHS", "NON_STANDARD_CLAUSE"];
export const matrixRuleRequestStepModeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["MatrixRuleRequest"]["stepMode"]> = ["SERIAL", "PARALLEL"];
export const matrixStepDtoRolesValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["MatrixStepDto"]["roles"]> = ["DEAL_DESK", "SALES_VP", "CFO"];
export const policyThresholdDtoThresholdTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PolicyThresholdDto"]["thresholdType"]> = ["DISCOUNT_PERCENT", "MARGIN_FLOOR", "TERM_MONTHS", "NON_STANDARD_CLAUSE"];
export const policyThresholdRequestThresholdTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PolicyThresholdRequest"]["thresholdType"]> = ["DISCOUNT_PERCENT", "MARGIN_FLOOR", "TERM_MONTHS", "NON_STANDARD_CLAUSE"];
export const submitForApprovalRequestVerdictValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SubmitForApprovalRequest"]["verdict"]> = ["PASS", "REQUIRES_APPROVAL", "BLOCKED"];
