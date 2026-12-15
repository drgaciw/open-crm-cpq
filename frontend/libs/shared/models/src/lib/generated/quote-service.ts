// Generated from quote-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/amendment-mapping-disputes/{amendmentId}/history": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteReleaseAndDisputeController_history"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-mapping-disputes/{amendmentId}/lines/{lineNumber}/dispute": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_disputeLine"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/amendment-mapping-disputes/{amendmentId}/lines/{lineNumber}/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_resolveLine"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-decision-audits": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CommercialDecisionAuditController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-decision-audits/subjects/{subjectId}/revisions/{businessRevision}/trace": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialDecisionAuditController_trace"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-decision-audits/{auditRecordId}/replay": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CommercialDecisionAuditController_replay"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-releases/active": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteReleaseAndDisputeController_active"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-releases/bindings": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_bindQuote"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-releases/promote": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_promote"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-releases/publish": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_publish"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/commercial-releases/rollback": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_rollback"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/continuation-relationships/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteReleaseAndDisputeController_evaluateRelationship"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/continuation-relationships/{continuationId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteReleaseAndDisputeController_listRelationships"];
        put?: never;
        post?: never;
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
        get?: never;
        put?: never;
        post: operations["LifecycleChangeController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/lifecycle-changes/{lifecycleChangeId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LifecycleChangeController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/lifecycle-changes/{lifecycleChangeId}:price": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LifecycleChangeController_price"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/lifecycle-changes/{lifecycleChangeId}:submit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LifecycleChangeController_submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteController_list"];
        put?: never;
        post: operations["QuoteController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/analytics/cycle-stats": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteAnalyticsController_getCycleStats"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/analytics/erosion-report": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteAnalyticsController_getErosionReport"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/approvals/inbox": {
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
    "/api/v1/quotes/approvals/pending": {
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
    "/api/v1/quotes/approvals/{approvalId}/approve": {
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
    "/api/v1/quotes/approvals/{approvalId}/escalate": {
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
    "/api/v1/quotes/approvals/{approvalId}/reject": {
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
    "/api/v1/quotes/compare": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ComparisonController_compare"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/continuations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteContinuationController_author"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/continuations/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteContinuationController_preview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/number/{quoteNumber}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteController_getByQuoteNumber"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteController_getById"];
        put: operations["QuoteController_update"];
        post?: never;
        delete: operations["QuoteController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/accept": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_accept"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/calculate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_calculate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/cancel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_cancel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/clone": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_cloneQuote"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/expire": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_expire"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/primary": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ComparisonController_markPrimary"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/reject": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_reject"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/revise": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteVersionController_revise"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/send": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_send"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/submit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteController_submit"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/versions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteVersionController_list"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/versions/compare": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteVersionController_compare"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{id}/versions/{versionNumber}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteVersionController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/amendment-approvals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AmendmentApprovalBffController_list"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalBffController_approve"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/amendment-approvals/{approvalId}/reject": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentApprovalBffController_reject"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/approvals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalController_getApprovals"];
        put?: never;
        post: operations["ApprovalController_submitForApproval"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/approvals/history": {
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
    "/api/v1/quotes/{quoteId}/approvals/matrix": {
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
    "/api/v1/quotes/{quoteId}/approvals/tier-suggestion": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ApprovalTierSuggestionController_tierSuggestion"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/approvals/{approvalId}/comments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_addCaseComment"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/deal-room/acceptance": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRoomController_captureAcceptance"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/deal-room/activity": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealRoomController_activity"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/deal-room/comments": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRoomController_comment"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/deal-room/share": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRoomController_share"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/deal-room/views": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRoomController_recordView"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/documents": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteDocumentController_list"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/documents/generate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteDocumentController_generate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/documents/{documentId}/download": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteDocumentController_download"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/evidence-chain": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["EvidenceChainController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/evidence-chain/export": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["EvidenceChainController_export"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/line-items": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["QuoteLineItemController_list"];
        put?: never;
        post: operations["QuoteLineItemController_add"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/line-items/bulk-remove": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteLineItemController_bulkRemove"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/line-items/group": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuoteLineItemController_group"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/line-items/{lineItemId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["QuoteLineItemController_update"];
        post?: never;
        delete: operations["QuoteLineItemController_remove"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/policy-evaluation": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ApprovalController_evaluatePolicy"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/policy-exceptions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["QuotePolicyExceptionController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/ramp-schedule/expand": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RampScheduleController_expand"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/quotes/{quoteId}/ramp-schedule/extend": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RampScheduleController_extend"];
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
        AmendmentDecisionRequest: {
            comment?: string | null;
            reason?: string | null;
        };
        AmendmentRoutingView: {
            approvalTier?: string | null;
            approvalType?: string | null;
            approverId?: string | null;
            /** Format: int64 */
            id?: number | null;
            quoteId?: string | null;
            requesterId?: string | null;
            status?: string | null;
        };
        ApiResponseAmendmentRoutingView: {
            data?: components["schemas"]["AmendmentRoutingView"];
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
        ApiResponseApprovalTierSuggestionDto: {
            data?: components["schemas"]["ApprovalTierSuggestionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialDecisionAuditModelsCommercialDecisionAuditRecord: {
            data?: components["schemas"]["CommercialDecisionAuditModelsCommercialDecisionAuditRecord"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialDecisionAuditModelsImmutableAuditTraceView: {
            data?: components["schemas"]["CommercialDecisionAuditModelsImmutableAuditTraceView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialDecisionAuditModelsStoredEvidenceReplayView: {
            data?: components["schemas"]["CommercialDecisionAuditModelsStoredEvidenceReplayView"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialReleaseModelsCommercialReleaseRecord: {
            data?: components["schemas"]["CommercialReleaseModelsCommercialReleaseRecord"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCommercialReleaseModelsQuoteRevisionReleaseBinding: {
            data?: components["schemas"]["CommercialReleaseModelsQuoteRevisionReleaseBinding"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContinuationRelationshipModelsAmendmentLineMapping: {
            data?: components["schemas"]["ContinuationRelationshipModelsAmendmentLineMapping"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContinuationRelationshipModelsContinuationRelationshipDecision: {
            data?: components["schemas"]["ContinuationRelationshipModelsContinuationRelationshipDecision"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDealRoomActivityDto: {
            data?: components["schemas"]["DealRoomActivityDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDealRoomShareDto: {
            data?: components["schemas"]["DealRoomShareDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseEvidenceChainDto: {
            data?: components["schemas"]["EvidenceChainDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLifecycleChangeResponse: {
            data?: components["schemas"]["LifecycleChangeResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAmendmentRoutingView: {
            data?: components["schemas"]["AmendmentRoutingView"][];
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
        ApiResponseListContinuationRelationshipModelsContinuationRelationshipDecision: {
            data?: components["schemas"]["ContinuationRelationshipModelsContinuationRelationshipDecision"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListContinuationRelationshipModelsDisputeHistoryRecord: {
            data?: components["schemas"]["ContinuationRelationshipModelsDisputeHistoryRecord"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListQuoteDocumentDto: {
            data?: components["schemas"]["QuoteDocumentDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListQuoteLineItemDto: {
            data?: components["schemas"]["QuoteLineItemDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListQuoteVersionDto: {
            data?: components["schemas"]["QuoteVersionDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRoutingApprovalDto: {
            data?: components["schemas"]["RoutingApprovalDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageDealRoomActivityDto: {
            data?: components["schemas"]["PageDealRoomActivityDto"];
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
        ApiResponsePageQuoteDto: {
            data?: components["schemas"]["PageQuoteDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePolicyExceptionResponse: {
            data?: components["schemas"]["PolicyExceptionResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteAnalyticsDtosQuoteCycleStatsResponse: {
            data?: components["schemas"]["QuoteAnalyticsDtosQuoteCycleStatsResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteAnalyticsDtosQuoteErosionReportResponse: {
            data?: components["schemas"]["QuoteAnalyticsDtosQuoteErosionReportResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteComparisonDto: {
            data?: components["schemas"]["QuoteComparisonDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteContinuationPolicyPlan: {
            data?: components["schemas"]["QuoteContinuationPolicyPlan"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteDocumentDto: {
            data?: components["schemas"]["QuoteDocumentDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteDto: {
            data?: components["schemas"]["QuoteDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteLineItemDto: {
            data?: components["schemas"]["QuoteLineItemDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuotePolicyEvaluationResponse: {
            data?: components["schemas"]["QuotePolicyEvaluationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteRevisionDto: {
            data?: components["schemas"]["QuoteRevisionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteVersionDiff: {
            data?: components["schemas"]["QuoteVersionDiff"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseQuoteVersionDto: {
            data?: components["schemas"]["QuoteVersionDto"];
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
        ApprovalCommentRequest: {
            body: string;
            /** Format: int64 */
            parentCommentId?: number | null;
        };
        ApprovalHistoryEntryDto: {
            actorId?: string | null;
            /** Format: int64 */
            approvalId?: number | null;
            body?: string | null;
            /** Format: int64 */
            commentId?: number | null;
            eventName?: string | null;
            fromTier?: string | null;
            /** Format: int64 */
            id?: number | null;
            kind?: string | null;
            /** Format: date-time */
            occurredAt?: string | null;
            /** Format: int64 */
            parentCommentId?: number | null;
            quoteId?: string | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            toTier?: string | null;
        };
        ApprovalRequestDto: {
            approver?: string;
            comments?: string;
            /** Format: date-time */
            createdAt?: string;
            /** Format: date-time */
            escalatedAt?: string;
            escalatedFromTier?: string;
            escalationPath?: string;
            /** Format: int32 */
            governingPeriod?: number;
            /** Format: int64 */
            id?: number;
            pricingFingerprint?: string;
            /** Format: int64 */
            quoteId?: number;
            reason?: string;
            /** Format: date-time */
            requestedAt?: string;
            requestedBy?: string;
            requestedDiscount?: number;
            /** Format: date-time */
            respondedAt?: string;
            /** Format: date-time */
            slaDeadline?: string;
            /** @enum {string} */
            status?: "PENDING" | "APPROVED" | "REJECTED" | "SUPERSEDED";
            /** Format: int64 */
            supersededBy?: number;
            /** @enum {string} */
            tier?: "DEAL_DESK" | "SALES_VP" | "CFO";
            uuid?: string;
        };
        ApprovalResponseRequest: {
            comments?: string | null;
        };
        ApprovalSubmitRequest: {
            /** Format: int64 */
            expectedVersion: number;
            /** @enum {string|null} */
            tier?: "DEAL_DESK" | "SALES_VP" | "CFO" | null;
        };
        ApprovalTierSuggestionDto: {
            /** @enum {string} */
            status?: "READY" | "PENDING" | "UNAVAILABLE";
            suggestion?: components["schemas"]["ApprovalTierSuggestionDtoSuggestion"];
        };
        ApprovalTierSuggestionDtoSuggestion: {
            advisory?: boolean;
            /** Format: date-time */
            computedAt?: string | null;
            /** Format: double */
            confidence?: number;
            model?: string | null;
            probabilities?: {
                [key: string]: number;
            } | null;
            rubricVersion?: string | null;
            value?: string | null;
        };
        BulkLineItemRemovalRequest: {
            /** Format: int64 */
            expectedQuoteVersion: number;
            lineItemIds: number[];
        };
        CaptureAcceptanceRequest: {
            token: string;
        };
        ChangeLineResponse: {
            actionCode?: string | null;
            amendMode?: string | null;
            configurationHash?: string | null;
            deltaQty?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            endQty?: string | null;
            /** Format: uuid */
            lineId?: string | null;
            /** Format: int32 */
            lineNo?: number | null;
            /** Format: int64 */
            observedCommercialRevision?: number | null;
            policyDecisionId?: string | null;
            policyId?: string | null;
            policyVersion?: string | null;
            pricebookVersion?: string | null;
            pricingTraceId?: string | null;
            productExternalId?: string | null;
            prorationMethod?: string | null;
            quantitySemantics?: string | null;
            startQty?: string | null;
            targetSubscriptionId?: string | null;
        };
        ChangeLineWrite: {
            actionCode: string;
            deltaQty: string;
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            endQty: string;
            /** Format: int64 */
            observedCommercialRevision?: number | null;
            productExternalId?: string | null;
            quantitySemantics: string;
            sourceAcceptedLineUuid?: string | null;
            startQty: string;
            targetSubscriptionId?: string | null;
        };
        CommercialDecisionAuditModelsCapabilityEvidenceBinding: {
            accountTier?: string | null;
            approvedReleaseId?: string | null;
            canonicalEvidenceDigest?: string | null;
            capabilityProfileVersion?: string | null;
            mediaEvidence?: components["schemas"]["CommercialDecisionAuditModelsMediaEvidenceRef"][] | null;
            observedReleaseId?: string | null;
            releaseIdentityObserved?: boolean;
            requestedModelId?: string | null;
            returnedModelId?: string | null;
            transport?: string | null;
        };
        CommercialDecisionAuditModelsCommercialDecisionAuditRecord: {
            advisoryEvaluationId?: string | null;
            appliedLineId?: string | null;
            authorizationId?: string | null;
            authorizedScope?: string | null;
            /** Format: int32 */
            businessRevision?: number;
            businessSubjectMutated?: boolean;
            calibrationVersion?: string | null;
            capabilityBinding?: components["schemas"]["CommercialDecisionAuditModelsCapabilityEvidenceBinding"] | null;
            correlationTraceId?: string | null;
            /** Format: date-time */
            effectiveTime?: string | null;
            evaluationId?: string | null;
            evaluatorId?: string | null;
            featureHash?: string | null;
            governanceVerdictId?: string | null;
            /** Format: uuid */
            id?: string | null;
            idempotentDuplicate?: boolean;
            intent?: string | null;
            pricingLineage?: components["schemas"]["CommercialDecisionAuditModelsPricingRuleOutcomeLineage"] | null;
            quarantineReason?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            recordedBy?: string | null;
            requalificationRequired?: boolean;
            rubricDigest?: string | null;
            rubricVersion?: string | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "SUPERSEDED" | "QUARANTINED_RELEASE_DRIFT" | null;
            subjectId?: string | null;
            subjectType?: string | null;
            tenantId?: string | null;
        };
        CommercialDecisionAuditModelsImmutableAuditTraceView: {
            activeRecord?: components["schemas"]["CommercialDecisionAuditModelsCommercialDecisionAuditRecord"] | null;
            /** Format: int32 */
            businessRevision?: number;
            complete?: boolean;
            correlationTraceId?: string | null;
            missingLinks?: components["schemas"]["CommercialDecisionAuditModelsMissingEvidenceLink"][] | null;
            offlineModelCallsMade?: boolean;
            records?: components["schemas"]["CommercialDecisionAuditModelsCommercialDecisionAuditRecord"][] | null;
            subjectId?: string | null;
            subjectType?: string | null;
            tenantId?: string | null;
            verdictFabricated?: boolean;
        };
        CommercialDecisionAuditModelsMediaEvidenceRef: {
            assetDigest?: string | null;
            authorizedRange?: string | null;
            transformationVersion?: string | null;
        };
        CommercialDecisionAuditModelsMissingEvidenceLink: {
            /** @enum {string|null} */
            linkType?: "ADVISORY_EVALUATION" | "PRICING_CALCULATION" | "WATERFALL_TRACE_DIGEST" | "INPUTS_SNAPSHOT_DIGEST" | "GOVERNANCE_VERDICT" | "AUTHORIZATION" | "APPLIED_LINE" | null;
            reason?: string | null;
        };
        CommercialDecisionAuditModelsPricingRuleOutcomeLineage: {
            inputsSnapshotDigest?: string | null;
            mode?: string | null;
            policyId?: string | null;
            policyVersion?: string | null;
            pricingCalculationId?: string | null;
            rulesFired?: string[] | null;
            waterfallTraceDigest?: string | null;
        };
        CommercialDecisionAuditModelsRecordCommercialDecisionCommand: {
            advisoryEvaluationId?: string | null;
            appliedLineId?: string | null;
            authorizationId?: string | null;
            authorizedScope?: string | null;
            /** Format: int32 */
            businessRevision?: number;
            calibrationVersion?: string | null;
            capabilityBinding?: components["schemas"]["CommercialDecisionAuditModelsCapabilityEvidenceBinding"] | null;
            correlationTraceId?: string | null;
            /** Format: date-time */
            effectiveTime?: string | null;
            evaluationId?: string | null;
            evaluatorId?: string | null;
            featureHash?: string | null;
            governanceVerdictId?: string | null;
            intent?: string | null;
            pricingLineage?: components["schemas"]["CommercialDecisionAuditModelsPricingRuleOutcomeLineage"] | null;
            rubricDigest?: string | null;
            rubricVersion?: string | null;
            subjectId?: string | null;
            subjectType?: string | null;
        };
        CommercialDecisionAuditModelsStoredEvidenceReplayView: {
            accountTier?: string | null;
            approvedReleaseId?: string | null;
            /** Format: uuid */
            auditRecordId?: string | null;
            /** Format: int32 */
            businessRevision?: number;
            canonicalEvidenceDigest?: string | null;
            capabilityProfileVersion?: string | null;
            mediaEvidence?: components["schemas"]["CommercialDecisionAuditModelsMediaEvidenceRef"][] | null;
            observedReleaseId?: string | null;
            releaseIdentityObserved?: boolean;
            requestedModelId?: string | null;
            resentRawEvidence?: boolean;
            returnedModelId?: string | null;
            subjectId?: string | null;
            tenantId?: string | null;
            transport?: string | null;
        };
        CommercialReleaseModelsBindQuoteReleaseCommand: {
            currency?: string | null;
            environment?: string | null;
            explicitReleaseKey?: string | null;
            /** Format: date */
            priceGuaranteeEndsAt?: string | null;
            pricingDependency?: components["schemas"]["CommercialReleaseModelsPricingDependencySnapshot"] | null;
            quantity?: number | null;
            quoteNumber?: string | null;
            /** Format: date */
            quoteValidUntil?: string | null;
            /** Format: int32 */
            revisionNumber?: number;
        };
        CommercialReleaseModelsCommercialReleaseRecord: {
            /** Format: date-time */
            activatedAt?: string | null;
            approverId?: string | null;
            authorId?: string | null;
            bundleVersion?: string | null;
            catalogVersion?: string | null;
            environment?: string | null;
            /** Format: uuid */
            id?: string | null;
            idempotencyKey?: string | null;
            listPriceMultiplier?: number | null;
            priceBookVersion?: string | null;
            /** Format: date-time */
            publishedAt?: string | null;
            releaseDigestSha256?: string | null;
            releaseKey?: string | null;
            /** Format: date-time */
            retiredAt?: string | null;
            ruleVersion?: string | null;
            schemaVersion?: string | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "PROMOTED" | "ACTIVE" | "RETIRED" | null;
            tenantId?: string | null;
        };
        CommercialReleaseModelsPricingDependencySnapshot: {
            billingUnit?: string | null;
            descriptiveCatalogListPrice?: number | null;
            effectiveUnitPrice?: number | null;
            priceBookVersion?: string | null;
            pricingCatalogUnit?: string | null;
            productPresentInPricing?: boolean;
            productSku?: string | null;
        };
        CommercialReleaseModelsPublishReleaseCommand: {
            bundleVersion?: string | null;
            catalogVersion?: string | null;
            environment?: string | null;
            idempotencyKey?: string | null;
            listPriceMultiplier?: number | null;
            priceBookVersion?: string | null;
            releaseKey?: string | null;
            ruleVersion?: string | null;
            schemaVersion?: string | null;
        };
        CommercialReleaseModelsQuoteRevisionReleaseBinding: {
            approvalRefreshRequired?: boolean;
            /** Format: date-time */
            boundAt?: string | null;
            bundleVersion?: string | null;
            calculationDigest?: string | null;
            catalogVersion?: string | null;
            currency?: string | null;
            environment?: string | null;
            /** Format: uuid */
            id?: string | null;
            pinnedNetAmount?: number | null;
            priceBookVersion?: string | null;
            /** Format: date */
            priceGuaranteeEndsAt?: string | null;
            quoteNumber?: string | null;
            /** Format: date */
            quoteValidUntil?: string | null;
            releaseKey?: string | null;
            /** Format: int32 */
            revisionNumber?: number;
            ruleVersion?: string | null;
            schemaVersion?: string | null;
            tenantId?: string | null;
        };
        CommercialReleaseModelsTransitionReleaseCommand: {
            environment?: string | null;
            idempotencyKey?: string | null;
            releaseKey?: string | null;
        };
        ContinuationLineItemRequest: {
            /** @enum {string|null} */
            action?: "UPDATE" | "REMOVE" | "ADD" | null;
            billingFrequency?: string | null;
            lineItemType?: string | null;
            productExternalId?: string | null;
            productName?: string | null;
            productType?: string | null;
            /** Format: int32 */
            quantity?: number | null;
            sourceSubscriptionLineUuid?: string | null;
            unitPrice?: number | null;
        };
        ContinuationRelationshipModelsAmendmentLineMapping: {
            amendmentId?: string | null;
            approvalsRefreshedAfterResolution?: boolean;
            disputeReason?: string | null;
            disputedBy?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: int32 */
            lineNumber?: number;
            mappingVersion?: string | null;
            proposedTargetSku?: string | null;
            repricedAfterResolution?: boolean;
            resolutionReason?: string | null;
            resolvedBy?: string | null;
            resolvedTargetSku?: string | null;
            revalidatedAfterResolution?: boolean;
            sourceSku?: string | null;
            /** @enum {string|null} */
            status?: "MAPPED" | "CONTESTED" | "RESOLVED" | null;
            tenantId?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
        };
        ContinuationRelationshipModelsContinuationRelationshipDecision: {
            continuationId?: string | null;
            /** Format: date-time */
            decidedAt?: string | null;
            /** @enum {string|null} */
            decision?: "ALLOWED_SAME_SKU" | "ALLOWED_SUCCESSOR" | "REJECTED" | null;
            /** Format: uuid */
            id?: string | null;
            lifecycleIntent?: string | null;
            /** Format: int32 */
            lineNumber?: number;
            reasonCode?: string | null;
            /** @enum {string|null} */
            relationshipType?: "SUCCESSOR" | "UPGRADE" | "ADD_ON" | "REPLACEMENT_RETIRED" | "NONE" | null;
            relationshipVersion?: string | null;
            sourceSku?: string | null;
            targetSku?: string | null;
            tenantId?: string | null;
        };
        ContinuationRelationshipModelsDisputeHistoryRecord: {
            actorId?: string | null;
            actorRole?: string | null;
            amendmentId?: string | null;
            /** @enum {string|null} */
            eventType?: "DISPUTED" | "RESOLVED" | "REVALIDATED_AND_REPRICED" | "APPLICATION_BLOCKED" | "APPLIED" | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: int32 */
            lineNumber?: number;
            mappingVersion?: string | null;
            /** Format: date-time */
            occurredAt?: string | null;
            previousTargetSku?: string | null;
            reason?: string | null;
            targetSku?: string | null;
            tenantId?: string | null;
        };
        ContinuationRelationshipModelsDisputeMappingCommand: {
            actorRole?: string | null;
            reason?: string | null;
        };
        ContinuationRelationshipModelsEvaluateRelationshipCommand: {
            availableRelationships?: components["schemas"]["ContinuationRelationshipModelsRelationshipEdge"][] | null;
            continuationId?: string | null;
            entitlementValid?: boolean;
            lifecycleIntent?: string | null;
            /** Format: int32 */
            lineNumber?: number;
            sourceSku?: string | null;
            targetSku?: string | null;
        };
        ContinuationRelationshipModelsRelationshipEdge: {
            active?: boolean;
            /** @enum {string|null} */
            relationshipType?: "SUCCESSOR" | "UPGRADE" | "ADD_ON" | "REPLACEMENT_RETIRED" | "NONE" | null;
            relationshipVersion?: string | null;
            sourceSku?: string | null;
            targetSku?: string | null;
        };
        ContinuationRelationshipModelsResolveDisputeCommand: {
            actorRole?: string | null;
            newMappingVersion?: string | null;
            newTargetSku?: string | null;
            resolutionReason?: string | null;
        };
        CreateLifecycleChangeRequest: {
            /** Format: date */
            actionDate: string;
            backdatingReasonCode?: string | null;
            /** Format: date */
            contractEffectiveDate: string;
            /** Format: uuid */
            contractId: string;
            currencyCode: string;
            /** Format: date */
            customerAcceptanceDate?: string | null;
            initiationTrigger: string;
            intent: string;
            lines: components["schemas"]["ChangeLineWrite"][];
            outputMode?: string | null;
            requestIdentifier?: string | null;
            /** Format: date */
            serviceActivationDate?: string | null;
            tid?: string | null;
        };
        DealRoomActivityDto: {
            actor?: string;
            comment?: string;
            /** Format: int64 */
            id?: number;
            /** Format: date-time */
            occurredAt?: string;
            /** Format: int64 */
            quoteId?: number;
            /** Format: int64 */
            shareId?: number;
            /** @enum {string} */
            type?: "SHARED" | "VIEW" | "COMMENT" | "ACCEPTED";
        };
        DealRoomCommentRequest: {
            comment: string;
        };
        DealRoomShareDto: {
            acceptanceToken?: string | null;
            /** Format: date-time */
            expiresAt?: string | null;
            /** Format: int64 */
            quoteId?: number | null;
            /** Format: int64 */
            quoteVersion?: number;
            /** Format: int64 */
            shareId?: number | null;
        };
        EvidenceChainDto: {
            advisoryEvidence?: components["schemas"]["QuoteAdvisoryEvidenceRecord"][];
            complete?: boolean;
            evaluatorInvoked?: boolean;
            /** Format: date-time */
            generatedAt?: string;
            links?: components["schemas"]["EvidenceLink"][];
            missingEvidence?: string[];
            /** Format: int64 */
            quoteId?: number;
            quoteNumber?: string;
            /** Format: uuid */
            quoteUuid?: string;
            /** Format: int32 */
            quoteVersion?: number;
        };
        EvidenceLink: {
            detail?: string | null;
            links?: {
                [key: string]: string;
            } | null;
            /** Format: date-time */
            occurredAt?: string | null;
            reference?: string | null;
            /** Format: int32 */
            sequence?: number;
            /** @enum {string|null} */
            stage?: "CONFIGURATION" | "CALCULATION" | "DECISION" | "DOCUMENT" | null;
            /** @enum {string|null} */
            status?: "PRESENT" | "MISSING" | "NOT_REQUIRED" | "UNAVAILABLE" | null;
        };
        GroupLinesRequest: {
            /** Format: int64 */
            expectedQuoteVersion: number;
            groupName?: string | null;
            lineItemIds: number[];
        };
        HybridMigrationContext: {
            bookValue?: number;
            /** Format: int32 */
            months?: number;
            pairId?: string;
            role?: string;
            /** Format: int32 */
            startMonth?: number;
        };
        JsonNode: Record<string, never>;
        LifecycleChangeResponse: {
            /** Format: date */
            actionDate?: string | null;
            approvalRef?: string | null;
            approvalTier?: string | null;
            backdatingReasonCode?: string | null;
            /** Format: date */
            contractEffectiveDate?: string | null;
            /** Format: uuid */
            contractId?: string | null;
            createdBy?: string | null;
            currencyCode?: string | null;
            /** Format: date */
            customerAcceptanceDate?: string | null;
            /** Format: date */
            entitlementEffectiveDate?: string | null;
            /** Format: uuid */
            id?: string | null;
            initiationTrigger?: string | null;
            intent?: string | null;
            lines?: components["schemas"]["ChangeLineResponse"][] | null;
            outputMode?: string | null;
            /** Format: int32 */
            revision?: number;
            /** Format: date */
            serviceActivationDate?: string | null;
            status?: string | null;
            /** Format: int64 */
            version?: number | null;
        };
        LineItemCreateRequest: {
            billingFrequency?: string | null;
            configurationHash?: string | null;
            hybridMigration?: components["schemas"]["HybridMigrationContext"] | null;
            lineItemType?: string | null;
            listPrice: number;
            notes?: string | null;
            productExternalId: string;
            productName?: string | null;
            productType?: string | null;
            /** Format: int32 */
            quantity?: number;
            schedule?: components["schemas"]["RampScheduleDto"] | null;
            /** Format: int32 */
            sortOrder?: number;
            sourceSubscriptionLineUuid?: string | null;
            unitOfMeasure?: string | null;
        };
        MatrixApprovalSubmitRequest: {
            breaches?: components["schemas"]["MatrixApprovalSubmitRequestBreach"][] | null;
            /** Format: int64 */
            matrixId?: number | null;
            verdict?: string | null;
        };
        MatrixApprovalSubmitRequestBreach: {
            actual?: number | null;
            amount: number;
            breachType: string;
            clauseCode?: string | null;
            limit?: number | null;
        };
        PageDealRoomActivityDto: {
            content?: components["schemas"]["DealRoomActivityDto"][];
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
        PageQuoteDto: {
            content?: components["schemas"]["QuoteDto"][];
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
        PolicyExceptionResponse: {
            /** Format: date-time */
            expiresAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            justification?: string | null;
            /** Format: int64 */
            policyId?: number | null;
            /** Format: int64 */
            quoteId?: number | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            recordedBy?: string | null;
        };
        PriceLifecycleChangeRequest: {
            /** Format: int64 */
            version: number;
        };
        PricedPeriodView: {
            discountRate?: number;
            explanationCodes?: string[];
            grossPeriodAmount?: number;
            migrationCredit?: number;
            /** Format: int32 */
            months?: number;
            netMonthly?: number;
            netUnitPrice?: number;
            periodAmount?: number;
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sequence?: number;
            /** Format: int32 */
            startMonth?: number;
            waterfall?: components["schemas"]["JsonNode"];
        };
        PriorTermUsageContext: {
            declaredInPricingPolicy?: boolean;
            measuredQuantity?: number | null;
            metricCode?: string | null;
            optIn?: boolean;
            /** Format: date */
            periodEnd?: string | null;
            /** Format: date */
            periodStart?: string | null;
        };
        QuoteAcceptedEventProrationSnapshot: {
            billingPeriodEnd?: string;
            billingPeriodStart?: string;
            endDate?: string;
            netMonthly?: number;
            netUnitPrice?: number;
            periodAmount?: number;
            /** Format: int32 */
            quantity?: number;
            startDate?: string;
        };
        QuoteAdvisoryEvidenceRecord: {
            advisoryEvaluationId?: string | null;
            approvedReleaseId?: string | null;
            authorizedActionId?: string | null;
            calibrationVersion?: string | null;
            canonicalEvidenceDigest?: string | null;
            capabilityProfileVersion?: string | null;
            evaluatorVersion?: string | null;
            featureHash?: string | null;
            /** Format: uuid */
            id?: string | null;
            observedReleaseId?: string | null;
            payloadJson?: string | null;
            policyVerdictId?: string | null;
            pricingCalculationId?: string | null;
            /** Format: uuid */
            quoteId?: string | null;
            /** Format: int32 */
            quoteVersion?: number;
            /** Format: date-time */
            recordedAt?: string | null;
            requestedModelId?: string | null;
            returnedModelId?: string | null;
            rubricDigest?: string | null;
            rubricVersion?: string | null;
            /** @enum {string|null} */
            status?: "CURRENT" | "STALE" | "SUPERSEDED" | "QUARANTINED" | null;
            tenantId?: string | null;
            traceId?: string | null;
        };
        QuoteAnalyticsDtosCurrencyErosionReport: {
            averageMarginPercent?: number | null;
            byProductFamily?: components["schemas"]["QuoteAnalyticsDtosErosionGroup"][] | null;
            byRegion?: components["schemas"]["QuoteAnalyticsDtosErosionGroup"][] | null;
            bySegment?: components["schemas"]["QuoteAnalyticsDtosErosionGroup"][] | null;
            currency?: string | null;
            erosionScore?: number | null;
            grossAmount?: number | null;
            guidanceDiscountRate?: number | null;
            /** Format: int64 */
            lineCount?: number;
            netAmount?: number | null;
            quarterlyTrend?: components["schemas"]["QuoteAnalyticsDtosQuarterlyErosionPoint"][] | null;
            /** Format: int64 */
            quoteCount?: number;
            realizedDiscountRate?: number | null;
            totalDiscountAmount?: number | null;
        };
        QuoteAnalyticsDtosCycleTimeGroup: {
            avgHours?: number | null;
            /** Format: int64 */
            completedCount?: number;
            key?: string | null;
            p50Hours?: number | null;
            p95Hours?: number | null;
            /** Format: int64 */
            quoteCount?: number;
        };
        QuoteAnalyticsDtosCycleTimeSummary: {
            avgHours?: number | null;
            p50Hours?: number | null;
            p95Hours?: number | null;
            /** Format: int64 */
            sampleCount?: number;
        };
        QuoteAnalyticsDtosErosionGroup: {
            averageMarginPercent?: number | null;
            erosionScore?: number | null;
            grossAmount?: number | null;
            guidanceDiscountRate?: number | null;
            key?: string | null;
            /** Format: int64 */
            lineCount?: number;
            netAmount?: number | null;
            /** Format: int64 */
            quoteCount?: number;
            realizedDiscountRate?: number | null;
            totalDiscountAmount?: number | null;
        };
        QuoteAnalyticsDtosQuarterlyErosionPoint: {
            averageMarginPercent?: number | null;
            erosionScore?: number | null;
            grossAmount?: number | null;
            guidanceDiscountRate?: number | null;
            /** Format: int64 */
            lineCount?: number;
            netAmount?: number | null;
            quarter?: string | null;
            /** Format: int64 */
            quoteCount?: number;
            realizedDiscountRate?: number | null;
            totalDiscountAmount?: number | null;
        };
        QuoteAnalyticsDtosQuoteCycleStatsResponse: {
            byRegion?: components["schemas"]["QuoteAnalyticsDtosCycleTimeGroup"][] | null;
            bySegment?: components["schemas"]["QuoteAnalyticsDtosCycleTimeGroup"][] | null;
            byStatus?: components["schemas"]["QuoteAnalyticsDtosCycleTimeGroup"][] | null;
            /** Format: int64 */
            completedQuotes?: number;
            countsByApprovalState?: {
                [key: string]: number;
            } | null;
            countsByApprovalTier?: {
                [key: string]: number;
            } | null;
            countsByStatus?: {
                [key: string]: number;
            } | null;
            overallCycleTime?: components["schemas"]["QuoteAnalyticsDtosCycleTimeSummary"] | null;
            /** Format: int64 */
            totalQuotes?: number;
        };
        QuoteAnalyticsDtosQuoteErosionReportResponse: {
            currencies?: components["schemas"]["QuoteAnalyticsDtosCurrencyErosionReport"][] | null;
            mixedCurrenciesNeverSummed?: boolean;
            /** Format: int64 */
            totalQuotes?: number;
        };
        QuoteComparisonDto: {
            /** Format: int64 */
            baselineQuoteId?: number | null;
            dealExternalId?: string | null;
            quotes?: components["schemas"]["QuoteComparisonDtoColumn"][] | null;
            unavailableFields?: string[] | null;
        };
        QuoteComparisonDtoColumn: {
            billingFrequencies?: string[] | null;
            currency?: string | null;
            delta?: components["schemas"]["QuoteComparisonDtoDelta"] | null;
            discountPercent?: number | null;
            discountTotal?: number | null;
            grandTotal?: number | null;
            /** Format: int64 */
            id?: number | null;
            /** Format: int32 */
            lineCount?: number;
            listTotal?: number | null;
            marginAmount?: number | null;
            marginPercent?: number | null;
            name?: string | null;
            netAmount?: number | null;
            paymentTerms?: string | null;
            primary?: boolean;
            quoteNumber?: string | null;
            skuDiff?: components["schemas"]["QuoteComparisonDtoSkuDiff"] | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "IN_REVIEW" | "PENDING_APPROVAL" | "APPROVED" | "SENT" | "ACCEPTED" | "EXPIRED" | "CANCELLED" | "REJECTED" | null;
            subtotal?: number | null;
            tax?: number | null;
            /** Format: int32 */
            termMonths?: number;
            /** Format: date */
            validUntil?: string | null;
        };
        QuoteComparisonDtoDelta: {
            comparableCurrency?: boolean;
            discountTotal?: number | null;
            grandTotal?: number | null;
            grandTotalPercent?: number | null;
            subtotal?: number | null;
            tax?: number | null;
        };
        QuoteComparisonDtoSkuDiff: {
            added?: string[] | null;
            changed?: string[] | null;
            removed?: string[] | null;
        };
        QuoteContinuationPolicyPeriod: {
            /** Format: int32 */
            months?: number;
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sequence?: number;
            /** Format: int32 */
            startMonth?: number;
            unitPrice?: number | null;
        };
        QuoteContinuationPolicyPlan: {
            /** Format: date */
            endDate?: string | null;
            initialProration?: components["schemas"]["QuoteAcceptedEventProrationSnapshot"] | null;
            ordinaryLinePricing?: boolean;
            periods?: components["schemas"]["QuoteContinuationPolicyPeriod"][] | null;
            /** Format: date */
            startDate?: string | null;
            tcv?: number | null;
            /** Format: int32 */
            termMonths?: number;
        };
        QuoteContinuationRequest: {
            contractLineId?: string | null;
            currency: string;
            customerExternalId: string;
            /** Format: date */
            effectiveDate?: string | null;
            lines?: components["schemas"]["ContinuationLineItemRequest"][] | null;
            name?: string | null;
            /** Format: int64 */
            observedRevision: number;
            /** @enum {string} */
            operation: "AMENDMENT" | "EXPANSION" | "RENEWAL" | "EXTENSION";
            priorTermUsageContext?: components["schemas"]["PriorTermUsageContext"] | null;
            /** Format: int32 */
            quantity?: number | null;
            renewalAssetIds?: string[] | null;
            /** @enum {string|null} */
            renewalCreationMode?: "AUTO_GENERATE" | "START_FROM_SCRATCH" | null;
            /** Format: uuid */
            renewalPolicyAccountId?: string | null;
            /** Format: uuid */
            renewalPolicyAgreementId?: string | null;
            /** @enum {string|null} */
            renewalSourceMode?: "FROM_ACTIVE_ASSETS" | null;
            sourceSubscriptionLineUuid?: string | null;
            systemInitiated?: boolean | null;
            targetSubscriptionNumber: string;
            /** Format: int32 */
            termMonths?: number | null;
            upliftPercent?: number | null;
        };
        QuoteCreateRequest: {
            /** @enum {string|null} */
            continuationOperation?: "AMENDMENT" | "EXPANSION" | "RENEWAL" | "EXTENSION" | null;
            crmDealType?: string | null;
            currency?: string | null;
            customerExternalId: string;
            dealExternalId?: string | null;
            /** @enum {string|null} */
            dealType?: "NEW" | "AMENDMENT" | "RENEWAL" | "EXPANSION" | null;
            description?: string | null;
            /** Format: int32 */
            durationInMonths?: number | null;
            /** Format: date */
            endDate?: string | null;
            name: string;
            notes?: string | null;
            /** Format: int64 */
            observedRevision?: number | null;
            /** Format: date */
            priceGuaranteeEndDate?: string | null;
            region?: string | null;
            /** Format: date */
            startDate?: string | null;
            /** Format: date */
            subscriptionEffectiveDate?: string | null;
            subscriptionType?: string | null;
            targetSubscriptionNumber?: string | null;
            /** Format: date */
            validUntil?: string | null;
        };
        QuoteDocumentDto: {
            contentType?: string;
            /** Format: date-time */
            createdAt?: string;
            /** @enum {string} */
            documentType?: "PROPOSAL" | "ORDER_FORM" | "SOW";
            fileName?: string;
            /** Format: int64 */
            fileSize?: number;
            generatedBy?: string;
            /** Format: int64 */
            id?: number;
            /** Format: int64 */
            quoteId?: number;
            uuid?: string;
        };
        QuoteDto: {
            acv?: number;
            /** @enum {string} */
            approvalState?: "NONE" | "PENDING" | "APPROVED" | "REJECTED";
            approvalTier?: string;
            arr?: number;
            commercialDependencyDigest?: string;
            /** @enum {string} */
            continuationOperation?: "AMENDMENT" | "EXPANSION" | "RENEWAL" | "EXTENSION";
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            customerExternalId?: string;
            dealExternalId?: string;
            /** @enum {string} */
            dealType?: "NEW" | "AMENDMENT" | "RENEWAL" | "EXPANSION";
            description?: string;
            /** Format: int32 */
            durationInMonths?: number;
            /** Format: date */
            endDate?: string;
            exitArr?: number;
            /** Format: int64 */
            id?: number;
            lineItems?: components["schemas"]["QuoteLineItemDto"][];
            name?: string;
            notes?: string;
            /** Format: int64 */
            observedRevision?: number;
            /** Format: date */
            priceGuaranteeEndDate?: string;
            priceStale?: boolean;
            primary?: boolean;
            quoteNumber?: string;
            rampGovernance?: components["schemas"]["RampGovernanceDto"];
            rampScheduleStale?: boolean;
            region?: string;
            /** Format: date */
            startDate?: string;
            /** @enum {string} */
            status?: "DRAFT" | "IN_REVIEW" | "PENDING_APPROVAL" | "APPROVED" | "SENT" | "ACCEPTED" | "EXPIRED" | "CANCELLED" | "REJECTED";
            /** Format: date */
            subscriptionEffectiveDate?: string;
            subscriptionType?: string;
            subtotal?: number;
            targetSubscriptionNumber?: string;
            tcv?: number;
            totalAmount?: number;
            totalDiscount?: number;
            totalTax?: number;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: date */
            validUntil?: string;
            /** Format: int64 */
            version?: number;
        };
        QuoteLineItemDto: {
            billingFrequency?: string;
            configurationHash?: string;
            /** Format: date-time */
            createdAt?: string;
            discountAmount?: number;
            discountRate?: number;
            extendedAmount?: number;
            groupName?: string;
            hybridMigration?: components["schemas"]["HybridMigrationContext"];
            /** Format: int64 */
            id?: number;
            initialProration?: components["schemas"]["QuoteAcceptedEventProrationSnapshot"];
            lineItemType?: string;
            /** Format: int32 */
            lineNumber?: number;
            listPrice?: number;
            marginFraction?: number;
            netPrice?: number;
            notes?: string;
            pricedPeriods?: components["schemas"]["PricedPeriodView"][];
            pricingExplanationCode?: string;
            productExternalId?: string;
            productName?: string;
            productType?: string;
            /** Format: int32 */
            quantity?: number;
            schedule?: components["schemas"]["RampScheduleDto"];
            /** Format: int32 */
            sortOrder?: number;
            sourceSubscriptionLineUuid?: string;
            unitOfMeasure?: string;
            unitPrice?: number;
            /** Format: date-time */
            updatedAt?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        QuotePolicyEvaluationResponse: {
            breaches?: components["schemas"]["QuotePolicyVerdictBreach"][] | null;
            /** Format: int64 */
            quoteId?: number | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            verdict?: string | null;
        };
        QuotePolicyVerdictBreach: {
            actual?: string | null;
            limit?: string | null;
            /** Format: int64 */
            policyId?: number | null;
            /** Format: int32 */
            policyVersion?: number | null;
            reasonCode?: string | null;
            thresholdType?: string | null;
        };
        QuoteRevisionDto: {
            /** Format: int32 */
            currentVersionNumber?: number;
            /** Format: int64 */
            quoteId?: number | null;
            quoteStatus?: string | null;
            /** Format: int64 */
            quoteVersion?: number | null;
            /** Format: int32 */
            revisedVersionNumber?: number;
        };
        QuoteSnapshot: {
            acv?: number | null;
            approvalState?: string | null;
            /** Format: int64 */
            approvalSubmissionId?: number | null;
            approvalTier?: string | null;
            arr?: number | null;
            continuationOperation?: string | null;
            currency?: string | null;
            customerExternalId?: string | null;
            dealExternalId?: string | null;
            dealType?: string | null;
            description?: string | null;
            /** Format: int32 */
            durationInMonths?: number | null;
            /** Format: date */
            endDate?: string | null;
            exitArr?: number | null;
            lines?: components["schemas"]["QuoteSnapshotLine"][] | null;
            name?: string | null;
            notes?: string | null;
            pricingWaterfallJson?: string | null;
            quoteNumber?: string | null;
            rampScheduleStale?: boolean;
            region?: string | null;
            /** Format: date */
            startDate?: string | null;
            status?: string | null;
            /** Format: date */
            subscriptionEffectiveDate?: string | null;
            subscriptionType?: string | null;
            subtotal?: number | null;
            targetSubscriptionNumber?: string | null;
            tcv?: number | null;
            totalAmount?: number | null;
            totalDiscount?: number | null;
            totalTax?: number | null;
            /** Format: date */
            validUntil?: string | null;
        };
        QuoteSnapshotLine: {
            billingFrequency?: string | null;
            configurationHash?: string | null;
            discountAmount?: number | null;
            discountRate?: number | null;
            extendedAmount?: number | null;
            groupName?: string | null;
            /** Format: int64 */
            lineItemId?: number | null;
            lineItemType?: string | null;
            lineItemUuid?: string | null;
            /** Format: int32 */
            lineNumber?: number | null;
            listPrice?: number | null;
            marginFraction?: number | null;
            netPrice?: number | null;
            notes?: string | null;
            pricingExplanationCode?: string | null;
            pricingWaterfallJson?: string | null;
            productExternalId?: string | null;
            productName?: string | null;
            productType?: string | null;
            /** Format: int32 */
            quantity?: number | null;
            rampSteps?: components["schemas"]["QuoteSnapshotRampStep"][] | null;
            /** Format: int32 */
            sortOrder?: number | null;
            unitOfMeasure?: string | null;
            unitPrice?: number | null;
        };
        QuoteSnapshotRampStep: {
            discountFraction?: number | null;
            /** Format: int32 */
            months?: number;
            priceBasis?: string | null;
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sequence?: number;
            /** Format: int32 */
            startMonth?: number;
            unitPrice?: number | null;
        };
        QuoteUpdateRequest: {
            clearEndDate?: boolean | null;
            clearStartDate?: boolean | null;
            /** @enum {string|null} */
            continuationOperation?: "AMENDMENT" | "EXPANSION" | "RENEWAL" | "EXTENSION" | null;
            currency?: string | null;
            dealExternalId?: string | null;
            description?: string | null;
            /** Format: int32 */
            durationInMonths?: number | null;
            /** Format: date */
            endDate?: string | null;
            name?: string | null;
            notes?: string | null;
            /** Format: int64 */
            observedRevision?: number | null;
            /** Format: date */
            priceGuaranteeEndDate?: string | null;
            region?: string | null;
            /** Format: date */
            startDate?: string | null;
            /** Format: date */
            subscriptionEffectiveDate?: string | null;
            subscriptionType?: string | null;
            targetSubscriptionNumber?: string | null;
            /** Format: date */
            validUntil?: string | null;
        };
        QuoteVersionDiff: {
            /** Format: int32 */
            from?: number;
            headerChanges?: components["schemas"]["QuoteVersionDiffFieldChange"][] | null;
            lines?: components["schemas"]["QuoteVersionDiffLineDiff"][] | null;
            /** Format: int64 */
            quoteId?: number | null;
            /** Format: int32 */
            to?: number;
            /** Format: int32 */
            unchangedLineCount?: number;
        };
        QuoteVersionDiffFieldChange: {
            after?: Record<string, never> | null;
            before?: Record<string, never> | null;
            field?: string | null;
        };
        QuoteVersionDiffLineDiff: {
            after?: components["schemas"]["QuoteSnapshotLine"] | null;
            before?: components["schemas"]["QuoteSnapshotLine"] | null;
            /** @enum {string|null} */
            change?: "ADDED" | "REMOVED" | "CHANGED" | null;
            changes?: components["schemas"]["QuoteVersionDiffFieldChange"][] | null;
            /** Format: int32 */
            lineNumber?: number | null;
        };
        QuoteVersionDto: {
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            current?: boolean;
            /** Format: int64 */
            quoteId?: number;
            quoteStatus?: string;
            reason?: string;
            snapshot?: components["schemas"]["QuoteSnapshot"];
            /** Format: int32 */
            versionNumber?: number;
        };
        RampEscalatorDto: {
            amount?: number;
            compounding?: boolean;
            /** Format: int32 */
            everyMonths?: number;
            /** @enum {string} */
            mode?: "PERCENT" | "AMOUNT";
            startPrice?: number;
        };
        RampExpandRequest: {
            /** Format: int32 */
            durationInMonths?: number | null;
            escalator?: components["schemas"]["RampEscalatorDto"] | null;
            /** Format: int32 */
            quantity?: number | null;
        };
        RampExtendRequest: {
            /** Format: int32 */
            durationInMonths?: number | null;
            escalator?: components["schemas"]["RampEscalatorDto"] | null;
            /** Format: int64 */
            expectedQuoteVersion?: number | null;
            /** Format: int64 */
            lineItemId?: number | null;
            steps?: components["schemas"]["RampStepDto"][] | null;
        };
        RampGovernanceDto: {
            discountPercent?: number | null;
            /** Format: int64 */
            governingLineItemId?: number | null;
            /** Format: int32 */
            governingPeriod?: number | null;
            hybridMigration?: components["schemas"]["HybridMigrationContext"] | null;
            reasons?: string[] | null;
            stepDown?: boolean;
        };
        RampScheduleDto: {
            /** Format: int32 */
            durationInMonths?: number;
            /** Format: date */
            endDate?: string;
            escalator?: components["schemas"]["RampEscalatorDto"];
            /** @enum {string} */
            quoteStatus?: "DRAFT" | "IN_REVIEW" | "PENDING_APPROVAL" | "APPROVED" | "SENT" | "ACCEPTED" | "EXPIRED" | "CANCELLED" | "REJECTED";
            /** Format: int64 */
            quoteVersion?: number;
            steps?: components["schemas"]["RampStepDto"][];
        };
        RampStepDto: {
            discountFraction?: number;
            /** Format: int32 */
            months?: number;
            /** @enum {string} */
            priceBasis?: "ABSOLUTE" | "DISCOUNT_FRACTION";
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sequence?: number;
            /** Format: int32 */
            startMonth?: number;
            unitPrice?: number;
        };
        RecordQuotePolicyExceptionRequest: {
            /** Format: date-time */
            expiresAt: string;
            justification: string;
            /** Format: int64 */
            policyId: number;
            /** Format: int64 */
            quoteVersion: number;
        };
        ReviseQuoteRequest: {
            /** Format: int64 */
            expectedQuoteVersion: number;
            reason?: string | null;
        };
        RoutingApprovalDto: {
            accountId?: string | null;
            approvalTier?: string | null;
            approvalType?: string | null;
            /** Format: date-time */
            approvedAt?: string | null;
            approverId?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            decisionComment?: string | null;
            /** Format: date-time */
            escalatedAt?: string | null;
            escalatedFromTier?: string | null;
            escalationPath?: string | null;
            /** Format: int32 */
            governingPeriod?: number | null;
            /** Format: int64 */
            id?: number | null;
            lineId?: string | null;
            /** Format: int64 */
            matrixId?: number | null;
            /** Format: int32 */
            matrixVersion?: number | null;
            pricingFingerprint?: string | null;
            quoteId?: string | null;
            quoteVersion?: string | null;
            reason?: string | null;
            /** Format: date-time */
            rejectedAt?: string | null;
            rejectionReason?: string | null;
            requestedDiscount?: number | null;
            requesterId?: string | null;
            /** Format: int32 */
            routingStep?: number | null;
            /** Format: date-time */
            slaDeadline?: string | null;
            status?: string | null;
            /** Format: date-time */
            submittedAt?: string | null;
            /** Format: date-time */
            supersededAt?: string | null;
            /** Format: int64 */
            supersededBy?: number | null;
            uuid?: string | null;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
        };
        VersionedCommand: {
            /** Format: int64 */
            version: number;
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
    QuoteReleaseAndDisputeController_history: {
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
                    "application/json": components["schemas"]["ApiResponseListContinuationRelationshipModelsDisputeHistoryRecord"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_disputeLine: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                amendmentId: string;
                lineNumber: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContinuationRelationshipModelsDisputeMappingCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContinuationRelationshipModelsAmendmentLineMapping"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_resolveLine: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                amendmentId: string;
                lineNumber: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContinuationRelationshipModelsResolveDisputeCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContinuationRelationshipModelsAmendmentLineMapping"];
                };
            };
        };
    };
    CommercialDecisionAuditController_record: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialDecisionAuditModelsRecordCommercialDecisionCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionAuditModelsCommercialDecisionAuditRecord"];
                };
            };
        };
    };
    CommercialDecisionAuditController_trace: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                subjectId: string;
                businessRevision: number;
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
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionAuditModelsImmutableAuditTraceView"];
                };
            };
        };
    };
    CommercialDecisionAuditController_replay: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                auditRecordId: string;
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
                    "application/json": components["schemas"]["ApiResponseCommercialDecisionAuditModelsStoredEvidenceReplayView"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_active: {
        parameters: {
            query: {
                environment: string;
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
                    "application/json": components["schemas"]["ApiResponseCommercialReleaseModelsCommercialReleaseRecord"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_bindQuote: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialReleaseModelsBindQuoteReleaseCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialReleaseModelsQuoteRevisionReleaseBinding"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_promote: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialReleaseModelsTransitionReleaseCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialReleaseModelsCommercialReleaseRecord"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_publish: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialReleaseModelsPublishReleaseCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialReleaseModelsCommercialReleaseRecord"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_rollback: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CommercialReleaseModelsTransitionReleaseCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCommercialReleaseModelsCommercialReleaseRecord"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_evaluateRelationship: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContinuationRelationshipModelsEvaluateRelationshipCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContinuationRelationshipModelsContinuationRelationshipDecision"];
                };
            };
        };
    };
    QuoteReleaseAndDisputeController_listRelationships: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                continuationId: string;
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
                    "application/json": components["schemas"]["ApiResponseListContinuationRelationshipModelsContinuationRelationshipDecision"];
                };
            };
        };
    };
    LifecycleChangeController_create: {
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
                "application/json": components["schemas"]["CreateLifecycleChangeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleChangeResponse"];
                };
            };
        };
    };
    LifecycleChangeController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                lifecycleChangeId: string;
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
                    "application/json": components["schemas"]["ApiResponseLifecycleChangeResponse"];
                };
            };
        };
    };
    LifecycleChangeController_price: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                lifecycleChangeId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PriceLifecycleChangeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleChangeResponse"];
                };
            };
        };
    };
    LifecycleChangeController_submit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                lifecycleChangeId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionedCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLifecycleChangeResponse"];
                };
            };
        };
    };
    QuoteController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                status?: "DRAFT" | "IN_REVIEW" | "PENDING_APPROVAL" | "APPROVED" | "SENT" | "ACCEPTED" | "EXPIRED" | "CANCELLED" | "REJECTED";
                dealType?: "NEW" | "AMENDMENT" | "RENEWAL" | "EXPANSION";
                customerExternalId?: string;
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
                    "application/json": components["schemas"]["ApiResponsePageQuoteDto"];
                };
            };
        };
    };
    QuoteController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["QuoteCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteAnalyticsController_getCycleStats: {
        parameters: {
            query?: {
                from?: string;
                to?: string;
                region?: string;
                dealType?: string;
                ownerId?: string;
                productId?: string;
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
                    "application/json": components["schemas"]["ApiResponseQuoteAnalyticsDtosQuoteCycleStatsResponse"];
                };
            };
        };
    };
    QuoteAnalyticsController_getErosionReport: {
        parameters: {
            query?: {
                from?: string;
                to?: string;
                region?: string;
                dealType?: string;
                currency?: string;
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
                    "application/json": components["schemas"]["ApiResponseQuoteAnalyticsDtosQuoteErosionReportResponse"];
                };
            };
        };
    };
    ApprovalMatrixController_inbox: {
        parameters: {
            query?: {
                tier?: string;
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
                    "application/json": components["schemas"]["ApiResponseListRoutingApprovalDto"];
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
    ApprovalController_approve: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                approvalId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ApprovalResponseRequest"];
            };
        };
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
    ApprovalController_escalate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                approvalId: number;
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
    ApprovalController_reject: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                approvalId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ApprovalResponseRequest"];
            };
        };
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
    ComparisonController_compare: {
        parameters: {
            query: {
                dealExternalId: string;
                quoteIds?: number[];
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
                    "application/json": components["schemas"]["ApiResponseQuoteComparisonDto"];
                };
            };
        };
    };
    QuoteContinuationController_author: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["QuoteContinuationRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteContinuationController_preview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["QuoteContinuationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteContinuationPolicyPlan"];
                };
            };
        };
    };
    QuoteController_getByQuoteNumber: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteNumber: string;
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_update: {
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
                "application/json": components["schemas"]["QuoteUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_delete: {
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
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    QuoteController_accept: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_approve: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_calculate: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_cancel: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_cloneQuote: {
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
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_expire: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    ComparisonController_markPrimary: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_reject: {
        parameters: {
            query?: {
                reason?: string;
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteVersionController_revise: {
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
                "application/json": components["schemas"]["ReviseQuoteRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteRevisionDto"];
                };
            };
        };
    };
    QuoteController_send: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteController_submit: {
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
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    QuoteVersionController_list: {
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
                    "application/json": components["schemas"]["ApiResponseListQuoteVersionDto"];
                };
            };
        };
    };
    QuoteVersionController_compare: {
        parameters: {
            query: {
                from: number;
                to: number;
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
                    "application/json": components["schemas"]["ApiResponseQuoteVersionDiff"];
                };
            };
        };
    };
    QuoteVersionController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                versionNumber: number;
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
                    "application/json": components["schemas"]["ApiResponseQuoteVersionDto"];
                };
            };
        };
    };
    AmendmentApprovalBffController_list: {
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
                    "application/json": components["schemas"]["ApiResponseListAmendmentRoutingView"];
                };
            };
        };
    };
    AmendmentApprovalBffController_approve: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
                approvalId: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["AmendmentDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentRoutingView"];
                };
            };
        };
    };
    AmendmentApprovalBffController_reject: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: string;
                approvalId: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["AmendmentDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentRoutingView"];
                };
            };
        };
    };
    ApprovalController_getApprovals: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
    ApprovalController_submitForApproval: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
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
    ApprovalController_getApprovalHistory: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
    ApprovalMatrixController_submit: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MatrixApprovalSubmitRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListRoutingApprovalDto"];
                };
            };
        };
    };
    ApprovalTierSuggestionController_tierSuggestion: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponseApprovalTierSuggestionDto"];
                };
            };
        };
    };
    ApprovalController_addCaseComment: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
                approvalId: number;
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
    DealRoomController_captureAcceptance: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CaptureAcceptanceRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDto"];
                };
            };
        };
    };
    DealRoomController_activity: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
            };
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponsePageDealRoomActivityDto"];
                };
            };
        };
    };
    DealRoomController_comment: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DealRoomCommentRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRoomActivityDto"];
                };
            };
        };
    };
    DealRoomController_share: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRoomShareDto"];
                };
            };
        };
    };
    DealRoomController_recordView: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRoomActivityDto"];
                };
            };
        };
    };
    QuoteDocumentController_list: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponseListQuoteDocumentDto"];
                };
            };
        };
    };
    QuoteDocumentController_generate: {
        parameters: {
            query?: {
                type?: "PROPOSAL" | "ORDER_FORM" | "SOW";
            };
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteDocumentDto"];
                };
            };
        };
    };
    QuoteDocumentController_download: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
                documentId: number;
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
                    "application/octet-stream": string;
                };
            };
        };
    };
    EvidenceChainController_get: {
        parameters: {
            query?: {
                version?: number;
            };
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponseEvidenceChainDto"];
                };
            };
        };
    };
    EvidenceChainController_export: {
        parameters: {
            query?: {
                format?: string;
            };
            header?: never;
            path: {
                quoteId: number;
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
                    "application/octet-stream": string;
                };
            };
        };
    };
    QuoteLineItemController_list: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponseListQuoteLineItemDto"];
                };
            };
        };
    };
    QuoteLineItemController_add: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LineItemCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteLineItemDto"];
                };
            };
        };
    };
    QuoteLineItemController_bulkRemove: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BulkLineItemRemovalRequest"];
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
    QuoteLineItemController_group: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["GroupLinesRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListQuoteLineItemDto"];
                };
            };
        };
    };
    QuoteLineItemController_update: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
                lineItemId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LineItemCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseQuoteLineItemDto"];
                };
            };
        };
    };
    QuoteLineItemController_remove: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
                lineItemId: number;
            };
            cookie?: never;
        };
        requestBody?: never;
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
    ApprovalController_evaluatePolicy: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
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
                    "application/json": components["schemas"]["ApiResponseQuotePolicyEvaluationResponse"];
                };
            };
        };
    };
    QuotePolicyExceptionController_record: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RecordQuotePolicyExceptionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePolicyExceptionResponse"];
                };
            };
        };
    };
    RampScheduleController_expand: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RampExpandRequest"];
            };
        };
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
    RampScheduleController_extend: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                quoteId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RampExtendRequest"];
            };
        };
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
}
type FlattenedDeepRequired<T> = {
    [K in keyof T]-?: FlattenedDeepRequired<T[K] extends unknown[] | undefined | null ? Extract<T[K], unknown[]>[number] : T[K]>;
};
type ReadonlyArray<T> = [
    Exclude<T, undefined>
] extends [
    unknown[]
] ? Readonly<Exclude<T, undefined>> : Readonly<Exclude<T, undefined>[]>;
export const pathsApiV1QuotesGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/quotes"]["get"]["parameters"]["query"]["status"]> = ["DRAFT", "IN_REVIEW", "PENDING_APPROVAL", "APPROVED", "SENT", "ACCEPTED", "EXPIRED", "CANCELLED", "REJECTED"];
export const pathsApiV1QuotesGetParametersQueryDealTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/quotes"]["get"]["parameters"]["query"]["dealType"]> = ["NEW", "AMENDMENT", "RENEWAL", "EXPANSION"];
export const pathsApiV1QuotesQuoteIdDocumentsGeneratePostParametersQueryTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/quotes/{quoteId}/documents/generate"]["post"]["parameters"]["query"]["type"]> = ["PROPOSAL", "ORDER_FORM", "SOW"];
export const approvalRequestDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalRequestDto"]["status"]> = ["PENDING", "APPROVED", "REJECTED", "SUPERSEDED"];
export const approvalRequestDtoTierValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalRequestDto"]["tier"]> = ["DEAL_DESK", "SALES_VP", "CFO"];
export const approvalTierSuggestionDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ApprovalTierSuggestionDto"]["status"]> = ["READY", "PENDING", "UNAVAILABLE"];
export const dealRoomActivityDtoTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DealRoomActivityDto"]["type"]> = ["SHARED", "VIEW", "COMMENT", "ACCEPTED"];
export const quoteContinuationRequestOperationValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteContinuationRequest"]["operation"]> = ["AMENDMENT", "EXPANSION", "RENEWAL", "EXTENSION"];
export const quoteDocumentDtoDocumentTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteDocumentDto"]["documentType"]> = ["PROPOSAL", "ORDER_FORM", "SOW"];
export const quoteDtoApprovalStateValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteDto"]["approvalState"]> = ["NONE", "PENDING", "APPROVED", "REJECTED"];
export const quoteDtoContinuationOperationValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteDto"]["continuationOperation"]> = ["AMENDMENT", "EXPANSION", "RENEWAL", "EXTENSION"];
export const quoteDtoDealTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteDto"]["dealType"]> = ["NEW", "AMENDMENT", "RENEWAL", "EXPANSION"];
export const quoteDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["QuoteDto"]["status"]> = ["DRAFT", "IN_REVIEW", "PENDING_APPROVAL", "APPROVED", "SENT", "ACCEPTED", "EXPIRED", "CANCELLED", "REJECTED"];
export const rampEscalatorDtoModeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RampEscalatorDto"]["mode"]> = ["PERCENT", "AMOUNT"];
export const rampScheduleDtoQuoteStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RampScheduleDto"]["quoteStatus"]> = ["DRAFT", "IN_REVIEW", "PENDING_APPROVAL", "APPROVED", "SENT", "ACCEPTED", "EXPIRED", "CANCELLED", "REJECTED"];
export const rampStepDtoPriceBasisValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["RampStepDto"]["priceBasis"]> = ["ABSOLUTE", "DISCOUNT_FRACTION"];
