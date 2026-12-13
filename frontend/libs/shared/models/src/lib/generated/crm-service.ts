// Generated from crm-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/activities": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ActivityController_timeline"];
        put?: never;
        post: operations["ActivityController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/activities/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ActivityController_getById"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/activities/{id}/complete": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ActivityController_complete"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/audit-entries": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AuditTrailController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContactController_list"];
        put?: never;
        post: operations["ContactController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContactController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{contactId}/consents": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContactConsentController_history"];
        put?: never;
        post: operations["ContactConsentController_record"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{contactId}/consents/{purpose}/revoke": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ContactConsentController_revoke"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ContactController_getById"];
        put: operations["ContactController_update"];
        post?: never;
        delete: operations["ContactController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{id}/duplicate-candidates": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DuplicateCandidateController_contactCandidates"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{subjectId}/facts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_proposeContact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{subjectId}/facts/proposals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FactController_listContactProposals"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{subjectId}/facts/{factId}/accept": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_acceptContact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/contacts/{subjectId}/facts/{factId}/dismiss": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_dismissContact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deal-registrations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealRegistrationController_listRegistrations"];
        put?: never;
        post: operations["DealRegistrationController_registerDeal"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deal-registrations/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealRegistrationController_getRegistration"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deal-registrations/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRegistrationController_approveRegistration"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deal-registrations/{id}/reject": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealRegistrationController_rejectRegistration"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealController_list"];
        put?: never;
        post: operations["DealController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/analytics/forecast": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["WinLossForecastController_getPipelineForecast"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/analytics/readiness": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellerReadinessController_getSellerReadiness"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/analytics/win-loss": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["WinLossForecastController_getWinLossSummary"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/pipeline": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealController_getPipelineSummary"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/reforecast/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentReforecastController_preview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/reforecast/trigger": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AmendmentReforecastController_trigger"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{dealId}/buying-roles": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealBuyingRoleController_list"];
        put?: never;
        post: operations["DealBuyingRoleController_assign"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{dealId}/buying-roles/{contactId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete: operations["DealBuyingRoleController_remove"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{dealId}/recommended-products": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RecommendedProductsController_recommendedProducts"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DealController_getById"];
        put: operations["DealController_update"];
        post?: never;
        delete: operations["DealController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{id}/advance": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealController_advanceStage"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{id}/lose": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealController_lose"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/deals/{id}/win": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["DealController_win"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FieldDefinitionController_list"];
        put?: never;
        post: operations["FieldDefinitionController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FieldDefinitionController_get"];
        put: operations["FieldDefinitionController_update"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}/archive": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FieldDefinitionController_archive"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}/options": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FieldDefinitionController_addOption"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}/options/{optionId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["FieldDefinitionController_renameOption"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}/options/{optionId}/archive": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FieldDefinitionController_archiveOption"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/field-definitions/{id}/values": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FieldDefinitionController_getValue"];
        put: operations["FieldDefinitionController_upsertValue"];
        post?: never;
        delete: operations["FieldDefinitionController_clearValue"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/guided-sessions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["GuidedSellingController_start"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/guided-sessions/questions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["GuidedSellingController_questions"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/guided-sessions/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["GuidedSellingController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/guided-sessions/{id}/answers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["GuidedSellingController_answer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/guided-sessions/{id}/derive": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["GuidedSellingController_derive"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LeadController_list"];
        put?: never;
        post: operations["LeadController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LeadController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/stats": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LeadController_getStatusCounts"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LeadController_getById"];
        put: operations["LeadController_update"];
        post?: never;
        delete: operations["LeadController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/{id}/contact": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LeadController_markContacted"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/{id}/convert": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LeadController_convert"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/{id}/lose": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LeadController_lose"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/leads/{id}/qualify": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LeadController_qualify"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/activities/{activityId}/share": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MailboxController_shareActivityBody"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/connections": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MailboxController_listConnections"];
        put?: never;
        post: operations["MailboxController_connect"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/connections/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post?: never;
        delete: operations["MailboxController_disconnect"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/connections/{id}/auto-capture": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["MailboxController_updateAutoCapture"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/connections/{id}/suggestions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["MailboxController_listSuggestions"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/connections/{id}/sync": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MailboxController_sync"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/suggestions/{id}/approve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MailboxController_approveSuggestion"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/mailbox/suggestions/{id}/dismiss": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["MailboxController_dismissSuggestion"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrganizationController_list"];
        put?: never;
        post: operations["OrganizationController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/merge": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AccountMergeController_merge"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/partners": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PartnerOnboardingController_listPartners"];
        put?: never;
        post: operations["PartnerOnboardingController_onboardPartner"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/partners/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PartnerOnboardingController_getPartner"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/partners/{id}/access-check": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PartnerOnboardingController_checkAccess"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/partners/{id}/scopes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PartnerOnboardingController_listScopedAccounts"];
        put?: never;
        post: operations["PartnerOnboardingController_assignScope"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/partners/{id}/status": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["PartnerOnboardingController_updateStatus"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrganizationController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/territory-rules": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["TerritoryAssignmentController_listRules"];
        put?: never;
        post: operations["TerritoryAssignmentController_createRule"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrganizationController_getById"];
        put: operations["OrganizationController_update"];
        post?: never;
        delete: operations["OrganizationController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/contacts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrganizationController_getContacts"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/duplicate-candidates": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["DuplicateCandidateController_organizationCandidates"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/hierarchy": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["OrganizationController_unavailableHierarchy"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/parent": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["OrganizationController_unavailableParent"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/segment": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["TerritoryAssignmentController_getSegment"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{id}/territory-assignment": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["TerritoryAssignmentController_assign"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{subjectId}/facts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_proposeOrganization"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{subjectId}/facts/proposals": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FactController_listOrganizationProposals"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{subjectId}/facts/{factId}/accept": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_acceptOrganization"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/organizations/{subjectId}/facts/{factId}/dismiss": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FactController_dismissOrganization"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/playbooks": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PlaybookController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/playbooks/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PlaybookController_getById"];
        put: operations["PlaybookController_update"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/playbooks/{id}/steps": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["PlaybookController_addStep"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/playbooks/{id}/steps/next": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["PlaybookController_nextStep"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/playbooks/{id}/steps/{stepId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["PlaybookController_updateStep"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/legal-holds": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RetentionController_holds"];
        put?: never;
        post: operations["RetentionController_placeHold"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/legal-holds/{holdId}/release": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["RetentionController_releaseHold"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/policies": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["RetentionController_policies"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/policies/{recordType}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["RetentionController_setPolicy"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/records/{recordType}/{recordId}/archive": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ArchivePurgeSuppressionController_archive"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/records/{recordType}/{recordId}/purge": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ArchivePurgeSuppressionController_purge"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/records/{recordType}/{recordId}/restore": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ArchivePurgeSuppressionController_restore"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/suppressions/contacts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ArchivePurgeSuppressionController_listSuppressedContacts"];
        put?: never;
        post: operations["ArchivePurgeSuppressionController_suppressContact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/retention/suppressions/domains": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ArchivePurgeSuppressionController_listSuppressedDomains"];
        put?: never;
        post: operations["ArchivePurgeSuppressionController_suppressDomain"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/saved-views": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SavedViewController_list"];
        put?: never;
        post: operations["SavedViewController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/saved-views/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SavedViewController_get"];
        put: operations["SavedViewController_update"];
        post?: never;
        delete: operations["SavedViewController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
}
export type webhooks = Record<string, never>;
export interface components {
    schemas: {
        AccountMergeRequest: {
            /** Format: int64 */
            mergedAwayId: number;
            /** Format: int64 */
            survivorId: number;
        };
        AccountMergeResult: {
            /** Format: int32 */
            contactsRepointed?: number;
            /** Format: int32 */
            dealsRepointed?: number;
            decidedBy?: string | null;
            /** Format: int32 */
            leadsRepointed?: number;
            mergeId?: string | null;
            mergedAwayAccountId?: string | null;
            /** Format: int64 */
            mergedAwayId?: number | null;
            survivorAccountId?: string | null;
            /** Format: int64 */
            survivorId?: number | null;
        };
        ActivityCreateRequest: {
            body?: string | null;
            /** Format: int64 */
            contactId?: number | null;
            /** Format: int64 */
            dealId?: number | null;
            /** Format: date-time */
            dueAt?: string | null;
            /** Format: date-time */
            occurredAt?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            subject?: string | null;
            /** @enum {string} */
            type: "NOTE" | "TASK" | "EMAIL" | "MEETING";
        };
        ActivityDto: {
            authorId?: string | null;
            /** @enum {string|null} */
            authorKind?: "USER" | "SERVICE" | null;
            body?: string | null;
            bodyShared?: boolean;
            calendarEventRef?: string | null;
            /** Format: date-time */
            completedAt?: string | null;
            /** Format: int64 */
            contactId?: number | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int64 */
            dealId?: number | null;
            /** Format: date-time */
            dueAt?: string | null;
            emailThreadRef?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** Format: int64 */
            mailboxConnectionId?: number | null;
            /** Format: date-time */
            occurredAt?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerUserId?: string | null;
            subject?: string | null;
            /** @enum {string|null} */
            type?: "NOTE" | "TASK" | "EMAIL" | "MEETING" | null;
            /** Format: date-time */
            updatedAt?: string | null;
            uuid?: string | null;
        };
        AmendmentReforecastDtosAuditSafeReforecastSummary: {
            camArr?: number | null;
            currencyCode?: string | null;
            dealId?: string | null;
            /** Format: uuid */
            documentId?: string | null;
            idempotencyKey?: string | null;
            /** Format: int32 */
            impactedLineCount?: number;
            /** Format: int32 */
            priorRevisionNo?: number | null;
            /** Format: int32 */
            revisionNo?: number;
            staleRevisionIgnored?: boolean;
            supersedesPriorRevision?: boolean;
            tcvDelta?: number | null;
            /** Format: int32 */
            termMonths?: number;
        };
        AmendmentReforecastDtosReforecastRequest: {
            amendmentCurrency?: string | null;
            camArr?: number | null;
            contentDigest?: string | null;
            dealAmount?: number | null;
            dealCurrency?: string | null;
            dealId?: string | null;
            deriveArrFromDealAmount?: boolean | null;
            /** Format: uuid */
            documentId?: string | null;
            /** Format: int32 */
            impactedLineCount?: number | null;
            /** Format: int32 */
            priorRevisionNo?: number | null;
            /** Format: int32 */
            revisionNo?: number | null;
            /** Format: int32 */
            termMonths?: number | null;
        };
        AmendmentReforecastDtosReforecastResponse: {
            amendmentEventsReserved?: boolean;
            dealMutated?: boolean;
            dryRun?: boolean;
            liveReforecastEnabled?: boolean;
            recordedPrincipal?: string | null;
            summary?: components["schemas"]["AmendmentReforecastDtosAuditSafeReforecastSummary"] | null;
        };
        AnswerQuestionRequest: {
            answer: string;
            questionKey: string;
        };
        ApiResponseAccountMergeResult: {
            data?: components["schemas"]["AccountMergeResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseActivityDto: {
            data?: components["schemas"]["ActivityDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAmendmentReforecastDtosReforecastResponse: {
            data?: components["schemas"]["AmendmentReforecastDtosReforecastResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseArchivePurgeSuppressionDtosRecordArchiveResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosRecordArchiveResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseArchivePurgeSuppressionDtosRecordPurgeResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosRecordPurgeResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseArchivePurgeSuppressionDtosSuppressedContactResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosSuppressedContactResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseArchivePurgeSuppressionDtosSuppressedDomainResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosSuppressedDomainResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseConsentResponse: {
            data?: components["schemas"]["ConsentResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseContactDto: {
            data?: components["schemas"]["ContactDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDealBuyingRoleDto: {
            data?: components["schemas"]["DealBuyingRoleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDealDto: {
            data?: components["schemas"]["DealDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseDealRegistrationDtosDealRegistrationResponse: {
            data?: components["schemas"]["DealRegistrationDtosDealRegistrationResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFactResponse: {
            data?: components["schemas"]["FactResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFieldDefinitionResponse: {
            data?: components["schemas"]["FieldDefinitionResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFieldValueResponse: {
            data?: components["schemas"]["FieldValueResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseGuidedSessionDto: {
            data?: components["schemas"]["GuidedSessionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLeadDto: {
            data?: components["schemas"]["LeadDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLegalHoldResponse: {
            data?: components["schemas"]["LegalHoldResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListActivityDto: {
            data?: components["schemas"]["ActivityDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListArchivePurgeSuppressionDtosSuppressedContactResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosSuppressedContactResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListArchivePurgeSuppressionDtosSuppressedDomainResponse: {
            data?: components["schemas"]["ArchivePurgeSuppressionDtosSuppressedDomainResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAuditEntryDto: {
            data?: components["schemas"]["AuditEntryDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListConsentResponse: {
            data?: components["schemas"]["ConsentResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListContactDto: {
            data?: components["schemas"]["ContactDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDealBuyingRoleDto: {
            data?: components["schemas"]["DealBuyingRoleDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDealDto: {
            data?: components["schemas"]["DealDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDealRegistrationDtosDealRegistrationResponse: {
            data?: components["schemas"]["DealRegistrationDtosDealRegistrationResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListDuplicateCandidateDto: {
            data?: components["schemas"]["DuplicateCandidateDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListFactResponse: {
            data?: components["schemas"]["FactResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListFieldDefinitionResponse: {
            data?: components["schemas"]["FieldDefinitionResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListGuidedQuestionDto: {
            data?: components["schemas"]["GuidedQuestionDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListLeadDto: {
            data?: components["schemas"]["LeadDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListLegalHoldResponse: {
            data?: components["schemas"]["LegalHoldResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListMailboxDtosContactCaptureSuggestionResponse: {
            data?: components["schemas"]["MailboxDtosContactCaptureSuggestionResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListMailboxDtosMailboxConnectionResponse: {
            data?: components["schemas"]["MailboxDtosMailboxConnectionResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListOrganizationDto: {
            data?: components["schemas"]["OrganizationDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPartnerOnboardingDtosPartnerAccountResponse: {
            data?: components["schemas"]["PartnerOnboardingDtosPartnerAccountResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPartnerOnboardingDtosPartnerAccountScopeResponse: {
            data?: components["schemas"]["PartnerOnboardingDtosPartnerAccountScopeResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPipelineSummaryDto: {
            data?: components["schemas"]["PipelineSummaryDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRecommendedProductDto: {
            data?: components["schemas"]["RecommendedProductDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListRetentionPolicyResponse: {
            data?: components["schemas"]["RetentionPolicyResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListSavedViewResponse: {
            data?: components["schemas"]["SavedViewResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListTerritoryRuleResponse: {
            data?: components["schemas"]["TerritoryRuleResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMailboxDtosContactCaptureSuggestionResponse: {
            data?: components["schemas"]["MailboxDtosContactCaptureSuggestionResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMailboxDtosMailboxConnectionResponse: {
            data?: components["schemas"]["MailboxDtosMailboxConnectionResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMailboxDtosMailboxSyncResponse: {
            data?: components["schemas"]["MailboxDtosMailboxSyncResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseMapLeadStatusLong: {
            data?: {
                [key: string]: number;
            };
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseOrganizationDto: {
            data?: components["schemas"]["OrganizationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseOrganizationSegmentResponse: {
            data?: components["schemas"]["OrganizationSegmentResponse"];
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
        ApiResponsePartnerOnboardingDtosPartnerAccessCheckResponse: {
            data?: components["schemas"]["PartnerOnboardingDtosPartnerAccessCheckResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePartnerOnboardingDtosPartnerAccountResponse: {
            data?: components["schemas"]["PartnerOnboardingDtosPartnerAccountResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePartnerOnboardingDtosPartnerAccountScopeResponse: {
            data?: components["schemas"]["PartnerOnboardingDtosPartnerAccountScopeResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePlaybookDto: {
            data?: components["schemas"]["PlaybookDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePlaybookNextStepResponse: {
            data?: components["schemas"]["PlaybookNextStepResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseRetentionPolicyResponse: {
            data?: components["schemas"]["RetentionPolicyResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSavedViewResponse: {
            data?: components["schemas"]["SavedViewResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSellerReadinessDtosSellerReadinessResponse: {
            data?: components["schemas"]["SellerReadinessDtosSellerReadinessResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseTerritoryRuleResponse: {
            data?: components["schemas"]["TerritoryRuleResponse"];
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
        ApiResponseWinLossForecastDtosPipelineForecastResponse: {
            data?: components["schemas"]["WinLossForecastDtosPipelineForecastResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseWinLossForecastDtosWinLossSummaryResponse: {
            data?: components["schemas"]["WinLossForecastDtosWinLossSummaryResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ArchivePurgeSuppressionDtosRecordArchiveResponse: {
            /** Format: date-time */
            archivedAt?: string | null;
            archivedBy?: string | null;
            recordId?: string | null;
            recordType?: string | null;
            state?: string | null;
        };
        ArchivePurgeSuppressionDtosRecordPurgeRequest: {
            onDemand?: boolean;
            reason: string;
        };
        ArchivePurgeSuppressionDtosRecordPurgeResponse: {
            /** Format: int64 */
            auditId?: number | null;
            purgeMode?: string | null;
            /** Format: date-time */
            purgedAt?: string | null;
            purgedBy?: string | null;
            reason?: string | null;
            recordId?: string | null;
            recordType?: string | null;
            suppressionRecorded?: boolean;
            tenantId?: string | null;
        };
        ArchivePurgeSuppressionDtosSuppressContactRequest: {
            email: string;
            reason: string;
        };
        ArchivePurgeSuppressionDtosSuppressDomainRequest: {
            domain: string;
            reason: string;
        };
        ArchivePurgeSuppressionDtosSuppressedContactResponse: {
            emailSha256?: string | null;
            /** Format: int64 */
            id?: number | null;
            reason?: string | null;
            /** Format: date-time */
            suppressedAt?: string | null;
            suppressedBy?: string | null;
            tenantId?: string | null;
        };
        ArchivePurgeSuppressionDtosSuppressedDomainResponse: {
            domainNormalized?: string | null;
            /** Format: int64 */
            id?: number | null;
            reason?: string | null;
            /** Format: date-time */
            suppressedAt?: string | null;
            suppressedBy?: string | null;
            tenantId?: string | null;
        };
        AssignBuyingRoleRequest: {
            /** Format: int64 */
            contactId: number;
            /** @enum {string} */
            role: "DECISION_MAKER" | "CHAMPION" | "ECONOMIC_BUYER" | "BILLING_CONTACT" | "TECHNICAL_EVALUATOR" | "BLOCKER";
        };
        AuditEntryDto: {
            action?: string | null;
            aggregateId?: string | null;
            aggregateType?: string | null;
            details?: string | null;
            entryHash?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** Format: date-time */
            occurredAt?: string | null;
            previousHash?: string | null;
            principal?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            tenantId?: string | null;
        };
        ConsentResponse: {
            id?: string | null;
            /** Format: date-time */
            occurredAt?: string | null;
            purpose?: string | null;
            recordedBy?: string | null;
            source?: string | null;
            /** @enum {string|null} */
            status?: "GRANTED" | "REVOKED" | null;
        };
        ContactCreateRequest: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            city?: string | null;
            country?: string | null;
            department?: string | null;
            /** Format: email */
            email?: string | null;
            firstName: string;
            jobTitle?: string | null;
            lastName: string;
            linkedinUrl?: string | null;
            mobile?: string | null;
            notes?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            phone?: string | null;
            postalCode?: string | null;
            primary?: boolean | null;
            state?: string | null;
        };
        ContactDto: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            city?: string | null;
            country?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            department?: string | null;
            email?: string | null;
            firstName?: string | null;
            fullName?: string | null;
            /** Format: int64 */
            id?: number | null;
            jobTitle?: string | null;
            lastName?: string | null;
            linkedinUrl?: string | null;
            mobile?: string | null;
            notes?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            organizationName?: string | null;
            ownerId?: string | null;
            phone?: string | null;
            postalCode?: string | null;
            primary?: boolean;
            state?: string | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "INACTIVE" | "DO_NOT_CONTACT" | "ARCHIVED" | null;
            /** Format: date-time */
            updatedAt?: string | null;
            updatedBy?: string | null;
            uuid?: string | null;
            /** Format: int64 */
            version?: number | null;
        };
        ContactUpdateRequest: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            city?: string | null;
            country?: string | null;
            department?: string | null;
            /** Format: email */
            email?: string | null;
            firstName?: string | null;
            jobTitle?: string | null;
            lastName?: string | null;
            linkedinUrl?: string | null;
            mobile?: string | null;
            notes?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            phone?: string | null;
            postalCode?: string | null;
            primary?: boolean | null;
            state?: string | null;
            /** @enum {string|null} */
            status?: "ACTIVE" | "INACTIVE" | "DO_NOT_CONTACT" | "ARCHIVED" | null;
        };
        DealBuyingRoleDto: {
            /** Format: int64 */
            contactId?: number;
            contactName?: string;
            /** Format: int64 */
            dealId?: number;
            /** Format: int64 */
            id?: number;
            /** @enum {string} */
            role?: "DECISION_MAKER" | "CHAMPION" | "ECONOMIC_BUYER" | "BILLING_CONTACT" | "TECHNICAL_EVALUATOR" | "BLOCKER";
            uuid?: string;
        };
        DealCreateRequest: {
            amount?: number | null;
            currency?: string | null;
            description?: string | null;
            /** Format: date */
            expectedCloseDate?: string | null;
            name: string;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            /** Format: int64 */
            primaryContactId?: number | null;
            /** Format: int32 */
            termMonths?: number | null;
            /** @enum {string|null} */
            type?: "NEW_BUSINESS" | "EXISTING_BUSINESS" | "RENEWAL" | "UPSELL" | "CROSS_SELL" | null;
        };
        DealDto: {
            acceptedQuoteId?: string;
            /** Format: date */
            actualCloseDate?: string;
            amount?: number;
            baseAmount?: number;
            baseCurrency?: string;
            baseWeightedAmount?: number;
            competitors?: string;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            description?: string;
            /** Format: date */
            expectedCloseDate?: string;
            fxRate?: number;
            /** Format: date-time */
            fxRateAsOf?: string;
            fxSource?: string;
            /** Format: int64 */
            id?: number;
            /** Format: date-time */
            lostAt?: string;
            lostReason?: string;
            name?: string;
            nextStep?: string;
            /** Format: date */
            nextStepDate?: string;
            /** Format: int64 */
            organizationId?: number;
            organizationName?: string;
            ownerId?: string;
            /** Format: int64 */
            primaryContactId?: number;
            primaryContactName?: string;
            /** Format: int32 */
            probability?: number;
            /** Format: int64 */
            sourceLeadId?: number;
            /** @enum {string} */
            stage?: "PROSPECTING" | "QUALIFICATION" | "NEEDS_ANALYSIS" | "PROPOSAL" | "NEGOTIATION" | "WON" | "LOST";
            /** Format: int32 */
            termMonths?: number;
            /** @enum {string} */
            type?: "NEW_BUSINESS" | "EXISTING_BUSINESS" | "RENEWAL" | "UPSELL" | "CROSS_SELL";
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
            weightedAmount?: number;
            /** Format: date-time */
            wonAt?: string;
        };
        DealLoseRequest: {
            reason: string;
        };
        DealRegistrationDtosApproveRegistrationRequest: {
            notes?: string | null;
        };
        DealRegistrationDtosDealRegistrationResponse: {
            /** Format: int64 */
            accountId?: number | null;
            approvedBy?: string | null;
            conflictFlagged?: boolean;
            conflictingRegistrationIds?: string[] | null;
            currencyCode?: string | null;
            dealName?: string | null;
            /** Format: date-time */
            decidedAt?: string | null;
            decisionNotes?: string | null;
            estimatedAmount?: number | null;
            /** Format: uuid */
            id?: string | null;
            partnerId?: string | null;
            /** Format: date-time */
            registeredAt?: string | null;
            registeredBy?: string | null;
            /** @enum {string|null} */
            status?: "SUBMITTED" | "CONFLICT_FLAGGED" | "APPROVED" | "REJECTED" | null;
            tenantId?: string | null;
        };
        DealRegistrationDtosRegisterDealRequest: {
            /** Format: int64 */
            accountId: number;
            currencyCode?: string | null;
            dealName: string;
            estimatedAmount?: number | null;
            partnerId: string;
        };
        DealRegistrationDtosRejectRegistrationRequest: {
            notes: string;
        };
        DealUpdateRequest: {
            amount?: number | null;
            currency?: string | null;
            description?: string | null;
            /** Format: date */
            expectedCloseDate?: string | null;
            name?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            /** Format: int64 */
            primaryContactId?: number | null;
            /** @enum {string|null} */
            stage?: "PROSPECTING" | "QUALIFICATION" | "NEEDS_ANALYSIS" | "PROPOSAL" | "NEGOTIATION" | "WON" | "LOST" | null;
            /** Format: int32 */
            termMonths?: number | null;
            /** @enum {string|null} */
            type?: "NEW_BUSINESS" | "EXISTING_BUSINESS" | "RENEWAL" | "UPSELL" | "CROSS_SELL" | null;
        };
        DuplicateCandidateDto: {
            /** Format: int64 */
            candidateId?: number | null;
            /** @enum {string|null} */
            candidateType?: "ORGANIZATION" | "CONTACT" | null;
            matchedValue?: string | null;
            /** @enum {string|null} */
            reason?: "DOMAIN" | "EMAIL" | "NAME_SAME_ORG" | null;
        };
        EvidenceRequest: {
            assertedValue?: string | null;
            /** @enum {string} */
            kind: "EXACT_EMAIL_MATCH" | "SYNCED_THREAD_REPLY" | "SIGNATURE_BLOCK" | "CITED_WEB_ANSWER";
            /** Format: date-time */
            observedAt?: string | null;
            originSource?: string | null;
            primaryObservationKey?: string | null;
            provenanceId?: string | null;
            url?: string | null;
        };
        FactEvidenceResponse: {
            assertedValue?: string | null;
            /** @enum {string|null} */
            kind?: "EXACT_EMAIL_MATCH" | "SYNCED_THREAD_REPLY" | "SIGNATURE_BLOCK" | "CITED_WEB_ANSWER" | null;
            /** Format: date-time */
            observedAt?: string | null;
            url?: string | null;
            weight?: number | null;
        };
        FactResponse: {
            appliedToRecord?: boolean;
            /** @enum {string|null} */
            band?: "VERIFIED" | "PROBABLE" | "POSSIBLE" | null;
            contradicting?: boolean;
            /** Format: date-time */
            decidedAt?: string | null;
            decidedBy?: string | null;
            evidence?: components["schemas"]["FactEvidenceResponse"][] | null;
            fieldKey?: string | null;
            humanProtected?: boolean;
            /** Format: int64 */
            id?: number | null;
            method?: string | null;
            /** Format: date-time */
            observedAt?: string | null;
            score?: number | null;
            sensitive?: boolean;
            /** @enum {string|null} */
            status?: "PROPOSED" | "APPLIED" | "DISMISSED" | "SUPERSEDED" | "UNRESOLVED" | "PROVENANCE" | null;
            stewardHold?: boolean;
            stored?: boolean;
            subjectId?: string | null;
            /** @enum {string|null} */
            subjectType?: "CONTACT" | "ORGANIZATION" | null;
            /** Format: date-time */
            supersededAt?: string | null;
            tenantId?: string | null;
            value?: string | null;
            weightCatalogVersion?: string | null;
            /** @enum {string|null} */
            writerKind?: "HUMAN" | "AGENT" | null;
        };
        FieldArchiveRequest: {
            /** Format: int64 */
            version: number;
        };
        FieldDefinitionCreateRequest: {
            agentBrief?: string | null;
            agentFilled: boolean;
            /** @enum {string} */
            entity: "ORGANIZATION" | "CONTACT" | "DEAL";
            key: string;
            label: string;
            options?: components["schemas"]["FieldOptionWriteRequest"][] | null;
            /** Format: int32 */
            position: number;
            required: boolean;
            showOnList: boolean;
            showOnRecord: boolean;
            /** @enum {string} */
            type: "TEXT" | "LONG_TEXT" | "NUMBER" | "DATE" | "CHECKBOX" | "SELECT" | "URL" | "EMAIL" | "PHONE" | "USER";
        };
        FieldDefinitionResponse: {
            agentBrief?: string | null;
            agentFilled?: boolean;
            /** Format: date-time */
            archivedAt?: string | null;
            createdBy?: string | null;
            /** @enum {string|null} */
            entity?: "ORGANIZATION" | "CONTACT" | "DEAL" | null;
            /** Format: int64 */
            id?: number | null;
            key?: string | null;
            label?: string | null;
            options?: components["schemas"]["FieldOptionResponse"][] | null;
            /** Format: int32 */
            position?: number;
            required?: boolean;
            showOnList?: boolean;
            showOnRecord?: boolean;
            standard?: boolean;
            /** @enum {string|null} */
            storageClass?: "TEXT" | "NUMERIC" | "DATE" | "BOOL" | "OPTION" | "USER" | null;
            tenant?: string | null;
            /** @enum {string|null} */
            type?: "TEXT" | "LONG_TEXT" | "NUMBER" | "DATE" | "CHECKBOX" | "SELECT" | "URL" | "EMAIL" | "PHONE" | "USER" | null;
            updatedBy?: string | null;
            /** Format: int64 */
            version?: number;
        };
        FieldDefinitionUpdateRequest: {
            agentBrief?: string | null;
            agentFilled?: boolean | null;
            key?: string | null;
            label?: string | null;
            /** Format: int32 */
            position?: number | null;
            required?: boolean | null;
            showOnList?: boolean | null;
            showOnRecord?: boolean | null;
            /** @enum {string|null} */
            type?: "TEXT" | "LONG_TEXT" | "NUMBER" | "DATE" | "CHECKBOX" | "SELECT" | "URL" | "EMAIL" | "PHONE" | "USER" | null;
            /** Format: int64 */
            version: number;
        };
        FieldOptionResponse: {
            /** Format: date-time */
            archivedAt?: string | null;
            createdBy?: string | null;
            /** Format: int64 */
            id?: number | null;
            label?: string | null;
            /** Format: int32 */
            position?: number;
            updatedBy?: string | null;
            /** Format: int64 */
            version?: number;
        };
        FieldOptionWriteRequest: {
            label: string;
            /** Format: int32 */
            position: number;
            /** Format: int64 */
            version?: number | null;
        };
        FieldValueResponse: {
            bool?: boolean | null;
            /** Format: int64 */
            contactId?: number | null;
            createdBy?: string | null;
            /** Format: date */
            date?: string | null;
            /** Format: int64 */
            dealId?: number | null;
            /** Format: int64 */
            definitionId?: number | null;
            /** Format: int64 */
            id?: number | null;
            numeric?: number | null;
            /** Format: int64 */
            optionId?: number | null;
            /** Format: int64 */
            organizationId?: number | null;
            text?: string | null;
            updatedBy?: string | null;
            userId?: string | null;
            /** Format: int64 */
            version?: number;
        };
        FieldValueWriteRequest: {
            bool?: boolean | null;
            /** Format: int64 */
            contactId?: number | null;
            /** Format: date */
            date?: string | null;
            /** Format: int64 */
            dealId?: number | null;
            numeric?: number | null;
            /** Format: int64 */
            optionId?: number | null;
            /** Format: int64 */
            organizationId?: number | null;
            referencedUser?: string | null;
            text?: string | null;
        };
        GuidedAnswerDto: {
            answer?: string | null;
            questionKey?: string | null;
        };
        GuidedQuestionDto: {
            allowedValues?: string[] | null;
            key?: string | null;
            prompt?: string | null;
        };
        GuidedRecommendationDto: {
            advisory?: boolean;
            optionKey?: string | null;
            optionValue?: string | null;
            productId?: string | null;
            rationale?: string | null;
        };
        GuidedSessionDto: {
            advisory?: boolean;
            answers?: components["schemas"]["GuidedAnswerDto"][] | null;
            /** Format: int64 */
            configurationSessionId?: number | null;
            constraintNote?: string | null;
            /** Format: int64 */
            dealId?: number | null;
            /** Format: date-time */
            derivedAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            productId?: string | null;
            rationale?: string | null;
            recommendations?: components["schemas"]["GuidedRecommendationDto"][] | null;
            recordedLocally?: boolean;
            selections?: {
                [key: string]: string;
            } | null;
            sellerActor?: string | null;
            /** @enum {string|null} */
            status?: "OPEN" | "DERIVED" | null;
            uuid?: string | null;
        };
        LeadCreateRequest: {
            campaign?: string | null;
            /** Format: int64 */
            contactId?: number | null;
            currency?: string | null;
            description?: string | null;
            estimatedValue?: number | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            /** @enum {string|null} */
            priority?: "LOW" | "MEDIUM" | "HIGH" | "URGENT" | null;
            source?: string | null;
            sourceDetail?: string | null;
            title: string;
        };
        LeadDto: {
            /** Format: date-time */
            assignedAt?: string;
            campaign?: string;
            /** Format: int64 */
            contactId?: number;
            contactName?: string;
            /** Format: date-time */
            convertedAt?: string;
            /** Format: int64 */
            convertedDealId?: number;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            description?: string;
            estimatedValue?: number;
            /** Format: date-time */
            firstContactedAt?: string;
            /** Format: int64 */
            id?: number;
            /** Format: date-time */
            lastContactedAt?: string;
            /** Format: date-time */
            lostAt?: string;
            lostReason?: string;
            nextAction?: string;
            /** Format: date-time */
            nextActionDate?: string;
            /** Format: int64 */
            organizationId?: number;
            organizationName?: string;
            ownerId?: string;
            /** @enum {string} */
            priority?: "LOW" | "MEDIUM" | "HIGH" | "URGENT";
            /** Format: date-time */
            qualifiedAt?: string;
            /** Format: int32 */
            score?: number;
            scoreSuggestion?: components["schemas"]["LeadScoreSuggestionDto"];
            source?: string;
            sourceDetail?: string;
            /** @enum {string} */
            status?: "NEW" | "CONTACTED" | "QUALIFIED" | "UNQUALIFIED" | "CONVERTED" | "LOST";
            title?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        LeadLoseRequest: {
            reason: string;
        };
        LeadScoreSuggestionDto: {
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
        LeadUpdateRequest: {
            campaign?: string | null;
            /** Format: int64 */
            contactId?: number | null;
            currency?: string | null;
            description?: string | null;
            estimatedValue?: number | null;
            /** Format: int64 */
            organizationId?: number | null;
            ownerId?: string | null;
            /** @enum {string|null} */
            priority?: "LOW" | "MEDIUM" | "HIGH" | "URGENT" | null;
            source?: string | null;
            sourceDetail?: string | null;
            title?: string | null;
        };
        LegalHoldReleaseRequest: {
            reason: string;
        };
        LegalHoldRequest: {
            reason: string;
            recordId: string;
            recordType: string;
        };
        LegalHoldResponse: {
            active?: boolean;
            holdId?: string | null;
            /** Format: date-time */
            placedAt?: string | null;
            placedBy?: string | null;
            reason?: string | null;
            recordId?: string | null;
            /** @enum {string|null} */
            recordType?: "CONTACT" | "ORGANIZATION" | "DEAL" | "LEAD" | null;
            releaseReason?: string | null;
            /** Format: date-time */
            releasedAt?: string | null;
            releasedBy?: string | null;
        };
        MailboxDtosAutoCaptureSettingRequest: {
            autoCreate?: boolean;
        };
        MailboxDtosConnectMailboxRequest: {
            accessToken: string;
            /** Format: email */
            mailboxEmail: string;
            provider: string;
            refreshToken?: string | null;
            scopes: string[];
            /** Format: date-time */
            tokenExpiresAt?: string | null;
        };
        MailboxDtosContactCaptureSuggestionResponse: {
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int64 */
            createdContactId?: number | null;
            /** Format: date-time */
            decidedAt?: string | null;
            decidedBy?: string | null;
            displayName?: string | null;
            email?: string | null;
            /** Format: int64 */
            id?: number | null;
            inferredDomain?: string | null;
            /** Format: int64 */
            inferredOrganizationId?: number | null;
            /** Format: int64 */
            mailboxConnectionId?: number | null;
            sourceRef?: string | null;
            sourceType?: string | null;
            status?: string | null;
            tenantId?: string | null;
        };
        MailboxDtosMailboxConnectionResponse: {
            autoCreate?: boolean;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            lastError?: string | null;
            /** Format: date-time */
            lastSyncedAt?: string | null;
            mailboxEmail?: string | null;
            provider?: string | null;
            /** Format: date-time */
            retryAfter?: string | null;
            scopes?: string[] | null;
            status?: string | null;
            syncCursor?: string | null;
            tenantId?: string | null;
            /** Format: date-time */
            tokenExpiresAt?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
            userId?: string | null;
        };
        MailboxDtosMailboxSyncRequest: {
            items?: components["schemas"]["MailboxDtosSyncItemInput"][] | null;
            nextCursor?: string | null;
            providerError?: string | null;
            /** Format: date-time */
            providerRetryAfter?: string | null;
        };
        MailboxDtosMailboxSyncResponse: {
            /** Format: int64 */
            connectionId?: number | null;
            /** Format: int32 */
            contactsAutoCreatedCount?: number;
            /** Format: int32 */
            droppedPersonalCount?: number;
            /** Format: int32 */
            duplicateSkippedCount?: number;
            /** Format: int32 */
            ingestedCount?: number;
            lastError?: string | null;
            /** Format: date-time */
            lastSyncedAt?: string | null;
            /** Format: date-time */
            retryAfter?: string | null;
            /** Format: int32 */
            skippedNoConsentCount?: number;
            status?: string | null;
            /** Format: int32 */
            suggestionsCreatedCount?: number;
            /** Format: int32 */
            suppressedSkippedCount?: number;
            syncCursor?: string | null;
        };
        MailboxDtosParticipantInput: {
            displayName?: string | null;
            email: string;
        };
        MailboxDtosSyncItemInput: {
            body?: string | null;
            externalRef: string;
            /** Format: date-time */
            occurredAt?: string | null;
            participants: components["schemas"]["MailboxDtosParticipantInput"][];
            subject?: string | null;
            type: string;
        };
        OrganizationCreateRequest: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            /** Format: int64 */
            annualRevenue?: number | null;
            city?: string | null;
            country?: string | null;
            description?: string | null;
            /** Format: int32 */
            employeeCount?: number | null;
            industry?: string | null;
            linkedinUrl?: string | null;
            name: string;
            ownerId?: string | null;
            /** Format: int64 */
            parentOrganizationId?: number | null;
            phone?: string | null;
            postalCode?: string | null;
            state?: string | null;
            territory?: string | null;
            /** @enum {string|null} */
            type?: "PROSPECT" | "CUSTOMER" | "PARTNER" | "VENDOR" | "COMPETITOR" | "OTHER" | null;
            website?: string | null;
            websiteDomain?: string | null;
        };
        OrganizationDto: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            /** Format: int64 */
            annualRevenue?: number | null;
            city?: string | null;
            /** Format: int32 */
            contactCount?: number | null;
            country?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            description?: string | null;
            /** Format: int32 */
            employeeCount?: number | null;
            /** Format: int64 */
            id?: number | null;
            industry?: string | null;
            linkedinUrl?: string | null;
            name?: string | null;
            ownerId?: string | null;
            /** Format: int64 */
            parentOrganizationId?: number | null;
            phone?: string | null;
            postalCode?: string | null;
            state?: string | null;
            territory?: string | null;
            /** @enum {string|null} */
            type?: "PROSPECT" | "CUSTOMER" | "PARTNER" | "VENDOR" | "COMPETITOR" | "OTHER" | null;
            /** Format: date-time */
            updatedAt?: string | null;
            updatedBy?: string | null;
            uuid?: string | null;
            /** Format: int64 */
            version?: number | null;
            website?: string | null;
            websiteDomain?: string | null;
        };
        /** @description GetSegment v1. organizationId is the account UUID. segment, territory and ruleId are null when assigned is false. */
        OrganizationSegmentResponse: {
            /** @description True when a territory and segment are assigned */
            assigned?: boolean;
            /**
             * @description Account UUID
             * @example 11111111-1111-1111-1111-111111111111
             */
            organizationId?: string | null;
            /**
             * Format: int64
             * @description Matching rule id, or null when unassigned
             */
            ruleId?: number | null;
            /** @description Assigned segment code, or null when unassigned */
            segment?: string | null;
            /** @description Assigned territory code, or null when unassigned */
            territory?: string | null;
        };
        OrganizationUpdateRequest: {
            addressLine1?: string | null;
            addressLine2?: string | null;
            /** Format: int64 */
            annualRevenue?: number | null;
            city?: string | null;
            country?: string | null;
            description?: string | null;
            /** Format: int32 */
            employeeCount?: number | null;
            industry?: string | null;
            linkedinUrl?: string | null;
            name?: string | null;
            ownerId?: string | null;
            /** Format: int64 */
            parentOrganizationId?: number | null;
            phone?: string | null;
            postalCode?: string | null;
            state?: string | null;
            territory?: string | null;
            /** @enum {string|null} */
            type?: "PROSPECT" | "CUSTOMER" | "PARTNER" | "VENDOR" | "COMPETITOR" | "OTHER" | null;
            website?: string | null;
            websiteDomain?: string | null;
        };
        PartnerOnboardingDtosAssignPartnerScopeRequest: {
            /** Format: int64 */
            customerOrganizationId: number;
            priceListId?: string | null;
        };
        PartnerOnboardingDtosOnboardPartnerRequest: {
            assignedPricebookId?: string | null;
            /** Format: int64 */
            organizationId: number;
            partnerName: string;
            partnerRole?: string | null;
            scopedAccounts?: components["schemas"]["PartnerOnboardingDtosAssignPartnerScopeRequest"][] | null;
            /** @enum {string|null} */
            status?: "PENDING" | "ACTIVE" | "SUSPENDED" | "OFFBOARDED" | null;
            tier: string;
        };
        PartnerOnboardingDtosPartnerAccessCheckResponse: {
            allowed?: boolean;
            /** Format: int64 */
            customerOrganizationId?: number | null;
            /** Format: uuid */
            partnerAccountId?: string | null;
            priceListId?: string | null;
        };
        PartnerOnboardingDtosPartnerAccountResponse: {
            assignedPricebookId?: string | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: date-time */
            onboardedAt?: string | null;
            onboardedBy?: string | null;
            /** Format: int64 */
            organizationId?: number | null;
            partnerName?: string | null;
            partnerRole?: string | null;
            scopes?: components["schemas"]["PartnerOnboardingDtosPartnerAccountScopeResponse"][] | null;
            /** @enum {string|null} */
            status?: "PENDING" | "ACTIVE" | "SUSPENDED" | "OFFBOARDED" | null;
            tenantId?: string | null;
            tier?: string | null;
        };
        PartnerOnboardingDtosPartnerAccountScopeResponse: {
            /** Format: date-time */
            assignedAt?: string | null;
            assignedBy?: string | null;
            /** Format: int64 */
            customerOrganizationId?: number | null;
            /** Format: uuid */
            id?: string | null;
            /** Format: uuid */
            partnerAccountId?: string | null;
            priceListId?: string | null;
        };
        PartnerOnboardingDtosUpdatePartnerStatusRequest: {
            /** @enum {string} */
            status: "PENDING" | "ACTIVE" | "SUSPENDED" | "OFFBOARDED";
        };
        PipelineSummaryDto: {
            baseCurrency?: string;
            /** Format: int64 */
            count?: number;
            /** @enum {string} */
            stage?: "PROSPECTING" | "QUALIFICATION" | "NEEDS_ANALYSIS" | "PROPOSAL" | "NEGOTIATION" | "WON" | "LOST";
            totalAmount?: number;
            /** Format: int64 */
            unconvertedCount?: number;
            weightedAmount?: number;
        };
        PlaybookCreateRequest: {
            name: string;
            steps?: components["schemas"]["PlaybookStepWriteRequest"][] | null;
        };
        PlaybookDto: {
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: int64 */
            id?: number | null;
            name?: string | null;
            steps?: components["schemas"]["PlaybookStepDto"][] | null;
            /** Format: date-time */
            updatedAt?: string | null;
            uuid?: string | null;
            /** Format: int32 */
            version?: number | null;
        };
        PlaybookNextStepResponse: {
            /** Format: int64 */
            playbookId?: number | null;
            stage?: string | null;
            step?: components["schemas"]["PlaybookStepDto"] | null;
            /** Format: int32 */
            version?: number | null;
        };
        PlaybookQuestionDto: {
            /** Format: int64 */
            id?: number | null;
            prompt?: string | null;
            /** Format: int32 */
            sortOrder?: number;
        };
        PlaybookQuestionWriteRequest: {
            prompt: string;
            /** Format: int32 */
            sortOrder?: number | null;
        };
        PlaybookStepDto: {
            /** Format: int64 */
            id?: number | null;
            questions?: components["schemas"]["PlaybookQuestionDto"][] | null;
            /** Format: int32 */
            sortOrder?: number;
            stage?: string | null;
        };
        PlaybookStepWriteRequest: {
            questions: components["schemas"]["PlaybookQuestionWriteRequest"][];
            /** Format: int32 */
            sortOrder?: number | null;
            stage: string;
        };
        PlaybookUpdateRequest: {
            name: string;
        };
        ProposeFactRequest: {
            evidence: components["schemas"]["EvidenceRequest"][];
            fieldKey: string;
            method: string;
            value: string;
        };
        RecommendedProductDto: {
            confidence?: number | null;
            productId?: string | null;
            rationale?: string | null;
        };
        RecordConsentRequest: {
            purpose: string;
            source: string;
        };
        RetentionPolicyRequest: {
            /** Format: int32 */
            retentionDays: number;
        };
        RetentionPolicyResponse: {
            /** @enum {string|null} */
            recordType?: "CONTACT" | "ORGANIZATION" | "DEAL" | "LEAD" | null;
            /** Format: int32 */
            retentionDays?: number;
            /** @enum {string|null} */
            source?: "CONFIGURED" | "DEFAULT" | null;
            /** Format: date-time */
            updatedAt?: string | null;
            updatedBy?: string | null;
        };
        RevokeConsentRequest: {
            source: string;
        };
        SavedViewCondition: {
            key: string;
            /** @enum {string} */
            op: "EQ" | "NEQ" | "CONTAINS" | "GT" | "GTE" | "LT" | "LTE" | "IS_EMPTY" | "IS_NOT_EMPTY";
            value?: string | null;
        };
        SavedViewCreateRequest: {
            columns: string[];
            /** @enum {string} */
            entity: "ORGANIZATION" | "CONTACT" | "DEAL";
            filter?: components["schemas"]["SavedViewCondition"][] | null;
            name: string;
            sort?: components["schemas"]["SavedViewSort"] | null;
            /** @enum {string} */
            visibility: "PRIVATE" | "TENANT";
        };
        SavedViewResponse: {
            columns?: string[] | null;
            createdBy?: string | null;
            /** @enum {string|null} */
            entity?: "ORGANIZATION" | "CONTACT" | "DEAL" | null;
            filter?: components["schemas"]["SavedViewCondition"][] | null;
            /** Format: int64 */
            id?: number | null;
            name?: string | null;
            owner?: string | null;
            sort?: components["schemas"]["SavedViewSort"] | null;
            tenant?: string | null;
            updatedBy?: string | null;
            /** Format: int64 */
            version?: number;
            /** @enum {string|null} */
            visibility?: "PRIVATE" | "TENANT" | null;
        };
        SavedViewSort: {
            /** @enum {string} */
            direction: "ASC" | "DESC";
            key: string;
        };
        SavedViewUpdateRequest: {
            columns: string[];
            filter?: components["schemas"]["SavedViewCondition"][] | null;
            name: string;
            sort?: components["schemas"]["SavedViewSort"] | null;
            /** Format: int64 */
            version: number;
            /** @enum {string} */
            visibility: "PRIVATE" | "TENANT";
        };
        SellerReadinessDtosContributingFact: {
            code?: string | null;
            /** Format: date-time */
            observedAt?: string | null;
            /** Format: int32 */
            pointsAwarded?: number;
            summary?: string | null;
        };
        SellerReadinessDtosSellerReadinessAssessment: {
            acceptedQuoteLinked?: boolean;
            calibratedOutcomeModelApproved?: boolean;
            closeWonGuard?: string | null;
            contributingFacts?: components["schemas"]["SellerReadinessDtosContributingFact"][] | null;
            /** Format: int64 */
            evidenceAgeDays?: number;
            forecastProbabilityUnchanged?: boolean;
            horizon?: string | null;
            missingItems?: string[] | null;
            nextPlaybookQuestion?: string | null;
            readinessLabel?: string | null;
            /** Format: int32 */
            readinessScore?: number;
            /** Format: int64 */
            targetId?: number | null;
            targetName?: string | null;
            targetType?: string | null;
        };
        SellerReadinessDtosSellerReadinessResponse: {
            assessments?: components["schemas"]["SellerReadinessDtosSellerReadinessAssessment"][] | null;
            calibratedOutcomeModelApproved?: boolean;
            closeWonGuard?: string | null;
            contributingFacts?: components["schemas"]["SellerReadinessDtosContributingFact"][] | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            /** Format: int64 */
            evidenceAgeDays?: number | null;
            forecastProbabilityUnchanged?: boolean;
            horizon?: string | null;
            missingItems?: string[] | null;
            nextPlaybookQuestion?: string | null;
            readinessLabel?: string | null;
            /** Format: int32 */
            readinessScore?: number | null;
            targetType?: string | null;
            tenantId?: string | null;
        };
        StartGuidedSessionRequest: {
            /** Format: int64 */
            dealId?: number | null;
        };
        TerritoryRuleRequest: {
            country: string;
            employeeRangeOrdered?: boolean;
            industry: string;
            /** Format: int32 */
            maxEmployeeCount?: number | null;
            /** Format: int32 */
            minEmployeeCount?: number | null;
            name: string;
            /** Format: int32 */
            priority?: number | null;
            segmentCode: string;
            state?: string | null;
            territoryCode: string;
        };
        TerritoryRuleResponse: {
            active?: boolean;
            country?: string | null;
            /** Format: int64 */
            id?: number | null;
            industry?: string | null;
            /** Format: int32 */
            maxEmployeeCount?: number | null;
            /** Format: int32 */
            minEmployeeCount?: number | null;
            name?: string | null;
            /** Format: int32 */
            priority?: number;
            segmentCode?: string | null;
            state?: string | null;
            territoryCode?: string | null;
        };
        WinLossForecastDtosCorrelationBucket: {
            averageCycleDays?: number | null;
            dimensionValue?: string | null;
            /** Format: int64 */
            lostCount?: number;
            /** Format: int64 */
            unconvertedCount?: number;
            winRate?: number | null;
            wonBaseAmount?: number | null;
            /** Format: int64 */
            wonCount?: number;
        };
        WinLossForecastDtosLossReasonBucket: {
            lostBaseAmount?: number | null;
            /** Format: int64 */
            lostCount?: number;
            reason?: string | null;
            /** Format: int64 */
            unconvertedCount?: number;
        };
        WinLossForecastDtosPipelineForecastResponse: {
            baseCurrency?: string | null;
            byStage?: components["schemas"]["WinLossForecastDtosStageForecastBucket"][] | null;
            /** Format: date-time */
            generatedAt?: string | null;
            historicalAdjustedForecastBaseAmount?: number | null;
            historicalWinRateApplied?: number | null;
            /** Format: int64 */
            openDealCount?: number;
            tenantId?: string | null;
            /** Format: int64 */
            unconvertedOpenCount?: number;
            unweightedPipelineBaseAmount?: number | null;
            weightedForecastBaseAmount?: number | null;
        };
        WinLossForecastDtosStageForecastBucket: {
            /** Format: int64 */
            dealCount?: number;
            /** @enum {string|null} */
            stage?: "PROSPECTING" | "QUALIFICATION" | "NEEDS_ANALYSIS" | "PROPOSAL" | "NEGOTIATION" | "WON" | "LOST" | null;
            stageProbability?: number | null;
            /** Format: int64 */
            unconvertedCount?: number;
            unweightedBaseAmount?: number | null;
            weightedBaseAmount?: number | null;
        };
        WinLossForecastDtosWinLossSummaryResponse: {
            averageLossCycleDays?: number | null;
            averageWinCycleDays?: number | null;
            baseCurrency?: string | null;
            byAmountBand?: components["schemas"]["WinLossForecastDtosCorrelationBucket"][] | null;
            byDealType?: components["schemas"]["WinLossForecastDtosCorrelationBucket"][] | null;
            byLossReason?: components["schemas"]["WinLossForecastDtosLossReasonBucket"][] | null;
            byOwner?: components["schemas"]["WinLossForecastDtosCorrelationBucket"][] | null;
            bySegment?: components["schemas"]["WinLossForecastDtosCorrelationBucket"][] | null;
            lostBaseAmount?: number | null;
            /** Format: int64 */
            lostCount?: number;
            overallWinRate?: number | null;
            tenantId?: string | null;
            /** Format: int64 */
            totalClosedDeals?: number;
            /** Format: int64 */
            unconvertedClosedCount?: number;
            wonBaseAmount?: number | null;
            /** Format: int64 */
            wonCount?: number;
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
    ActivityController_timeline: {
        parameters: {
            query?: {
                organizationId?: number;
                contactId?: number;
                dealId?: number;
                type?: "NOTE" | "TASK" | "EMAIL" | "MEETING";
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
                    "application/json": components["schemas"]["ApiResponseListActivityDto"];
                };
            };
        };
    };
    ActivityController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ActivityCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseActivityDto"];
                };
            };
        };
    };
    ActivityController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseActivityDto"];
                };
            };
        };
    };
    ActivityController_complete: {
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
                    "application/json": components["schemas"]["ApiResponseActivityDto"];
                };
            };
        };
    };
    AuditTrailController_search: {
        parameters: {
            query?: {
                tenantId?: string;
                aggregateType?: string;
                aggregateId?: string;
                principal?: string;
                from?: string;
                to?: string;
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
                    "application/json": components["schemas"]["ApiResponseListAuditEntryDto"];
                };
            };
        };
    };
    ContactController_list: {
        parameters: {
            query?: {
                status?: "ACTIVE" | "INACTIVE" | "DO_NOT_CONTACT" | "ARCHIVED";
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
                    "application/json": components["schemas"]["ApiResponseListContactDto"];
                };
            };
        };
    };
    ContactController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ContactCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContactDto"];
                };
            };
        };
    };
    ContactController_search: {
        parameters: {
            query: {
                q: string;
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
                    "application/json": components["schemas"]["ApiResponseListContactDto"];
                };
            };
        };
    };
    ContactConsentController_history: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                contactId: number;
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
                    "application/json": components["schemas"]["ApiResponseListConsentResponse"];
                };
            };
        };
    };
    ContactConsentController_record: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                contactId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RecordConsentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConsentResponse"];
                };
            };
        };
    };
    ContactConsentController_revoke: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                contactId: number;
                purpose: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RevokeConsentRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConsentResponse"];
                };
            };
        };
    };
    ContactController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseContactDto"];
                };
            };
        };
    };
    ContactController_update: {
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
                "application/json": components["schemas"]["ContactUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseContactDto"];
                };
            };
        };
    };
    ContactController_delete: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    DuplicateCandidateController_contactCandidates: {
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
                    "application/json": components["schemas"]["ApiResponseListDuplicateCandidateDto"];
                };
            };
        };
    };
    FactController_proposeContact: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProposeFactRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    FactController_listContactProposals: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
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
                    "application/json": components["schemas"]["ApiResponseListFactResponse"];
                };
            };
        };
    };
    FactController_acceptContact: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
                factId: number;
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
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    FactController_dismissContact: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
                factId: number;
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
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    DealRegistrationController_listRegistrations: {
        parameters: {
            query?: {
                accountId?: number;
                status?: "SUBMITTED" | "CONFLICT_FLAGGED" | "APPROVED" | "REJECTED";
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
                    "application/json": components["schemas"]["ApiResponseListDealRegistrationDtosDealRegistrationResponse"];
                };
            };
        };
    };
    DealRegistrationController_registerDeal: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DealRegistrationDtosRegisterDealRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRegistrationDtosDealRegistrationResponse"];
                };
            };
        };
    };
    DealRegistrationController_getRegistration: {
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
                    "application/json": components["schemas"]["ApiResponseDealRegistrationDtosDealRegistrationResponse"];
                };
            };
        };
    };
    DealRegistrationController_approveRegistration: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: string;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["DealRegistrationDtosApproveRegistrationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRegistrationDtosDealRegistrationResponse"];
                };
            };
        };
    };
    DealRegistrationController_rejectRegistration: {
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
                "application/json": components["schemas"]["DealRegistrationDtosRejectRegistrationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealRegistrationDtosDealRegistrationResponse"];
                };
            };
        };
    };
    DealController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                stage?: "PROSPECTING" | "QUALIFICATION" | "NEEDS_ANALYSIS" | "PROPOSAL" | "NEGOTIATION" | "WON" | "LOST";
                organizationId?: number;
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
                    "application/json": components["schemas"]["ApiResponseListDealDto"];
                };
            };
        };
    };
    DealController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["DealCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    WinLossForecastController_getPipelineForecast: {
        parameters: {
            query?: {
                targetCloseBefore?: string;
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
                    "application/json": components["schemas"]["ApiResponseWinLossForecastDtosPipelineForecastResponse"];
                };
            };
        };
    };
    SellerReadinessController_getSellerReadiness: {
        parameters: {
            query?: {
                dealId?: number;
                leadId?: number;
                horizon?: string;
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
                    "application/json": components["schemas"]["ApiResponseSellerReadinessDtosSellerReadinessResponse"];
                };
            };
        };
    };
    WinLossForecastController_getWinLossSummary: {
        parameters: {
            query?: {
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
                    "application/json": components["schemas"]["ApiResponseWinLossForecastDtosWinLossSummaryResponse"];
                };
            };
        };
    };
    DealController_getPipelineSummary: {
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
                    "application/json": components["schemas"]["ApiResponseListPipelineSummaryDto"];
                };
            };
        };
    };
    AmendmentReforecastController_preview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentReforecastDtosReforecastRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentReforecastDtosReforecastResponse"];
                };
            };
        };
    };
    AmendmentReforecastController_trigger: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AmendmentReforecastDtosReforecastRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAmendmentReforecastDtosReforecastResponse"];
                };
            };
        };
    };
    DealController_search: {
        parameters: {
            query: {
                q: string;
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
                    "application/json": components["schemas"]["ApiResponseListDealDto"];
                };
            };
        };
    };
    DealBuyingRoleController_list: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                dealId: number;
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
                    "application/json": components["schemas"]["ApiResponseListDealBuyingRoleDto"];
                };
            };
        };
    };
    DealBuyingRoleController_assign: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                dealId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AssignBuyingRoleRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealBuyingRoleDto"];
                };
            };
        };
    };
    DealBuyingRoleController_remove: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                dealId: number;
                contactId: number;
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
    RecommendedProductsController_recommendedProducts: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                dealId: number;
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
                    "application/json": components["schemas"]["ApiResponseListRecommendedProductDto"];
                };
            };
        };
    };
    DealController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    DealController_update: {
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
                "application/json": components["schemas"]["DealUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    DealController_delete: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    DealController_advanceStage: {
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
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    DealController_lose: {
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
                "application/json": components["schemas"]["DealLoseRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    DealController_win: {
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
                    "application/json": components["schemas"]["ApiResponseDealDto"];
                };
            };
        };
    };
    FieldDefinitionController_list: {
        parameters: {
            query: {
                tenant: string;
                entity: "ORGANIZATION" | "CONTACT" | "DEAL";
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
                    "application/json": components["schemas"]["ApiResponseListFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_create: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldDefinitionCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_get: {
        parameters: {
            query: {
                tenant: string;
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
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_update: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldDefinitionUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_archive: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldArchiveRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_addOption: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldOptionWriteRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_renameOption: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
                optionId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldOptionWriteRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_archiveOption: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
                optionId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldArchiveRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldDefinitionResponse"];
                };
            };
        };
    };
    FieldDefinitionController_getValue: {
        parameters: {
            query: {
                tenant: string;
                organizationId?: number;
                contactId?: number;
                dealId?: number;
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
                    "application/json": components["schemas"]["ApiResponseFieldValueResponse"];
                };
            };
        };
    };
    FieldDefinitionController_upsertValue: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FieldValueWriteRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFieldValueResponse"];
                };
            };
        };
    };
    FieldDefinitionController_clearValue: {
        parameters: {
            query: {
                tenant: string;
                organizationId?: number;
                contactId?: number;
                dealId?: number;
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
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
            };
        };
    };
    GuidedSellingController_start: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["StartGuidedSessionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseGuidedSessionDto"];
                };
            };
        };
    };
    GuidedSellingController_questions: {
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
                    "application/json": components["schemas"]["ApiResponseListGuidedQuestionDto"];
                };
            };
        };
    };
    GuidedSellingController_get: {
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
                    "application/json": components["schemas"]["ApiResponseGuidedSessionDto"];
                };
            };
        };
    };
    GuidedSellingController_answer: {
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
                "application/json": components["schemas"]["AnswerQuestionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseGuidedSessionDto"];
                };
            };
        };
    };
    GuidedSellingController_derive: {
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
                    "application/json": components["schemas"]["ApiResponseGuidedSessionDto"];
                };
            };
        };
    };
    LeadController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                status?: "NEW" | "CONTACTED" | "QUALIFIED" | "UNQUALIFIED" | "CONVERTED" | "LOST";
                priority?: "LOW" | "MEDIUM" | "HIGH" | "URGENT";
                q?: string;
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
                    "application/json": components["schemas"]["ApiResponseListLeadDto"];
                };
            };
        };
    };
    LeadController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LeadCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_search: {
        parameters: {
            query: {
                q: string;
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
                    "application/json": components["schemas"]["ApiResponseListLeadDto"];
                };
            };
        };
    };
    LeadController_getStatusCounts: {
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
                    "application/json": components["schemas"]["ApiResponseMapLeadStatusLong"];
                };
            };
        };
    };
    LeadController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_update: {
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
                "application/json": components["schemas"]["LeadUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_delete: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    LeadController_markContacted: {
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
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_convert: {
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
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_lose: {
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
                "application/json": components["schemas"]["LeadLoseRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    LeadController_qualify: {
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
                    "application/json": components["schemas"]["ApiResponseLeadDto"];
                };
            };
        };
    };
    MailboxController_shareActivityBody: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                activityId: number;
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
                    "application/json": components["schemas"]["ApiResponseActivityDto"];
                };
            };
        };
    };
    MailboxController_listConnections: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseListMailboxDtosMailboxConnectionResponse"];
                };
            };
        };
    };
    MailboxController_connect: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MailboxDtosConnectMailboxRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMailboxDtosMailboxConnectionResponse"];
                };
            };
        };
    };
    MailboxController_disconnect: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseMailboxDtosMailboxConnectionResponse"];
                };
            };
        };
    };
    MailboxController_updateAutoCapture: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["MailboxDtosAutoCaptureSettingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMailboxDtosMailboxConnectionResponse"];
                };
            };
        };
    };
    MailboxController_listSuggestions: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseListMailboxDtosContactCaptureSuggestionResponse"];
                };
            };
        };
    };
    MailboxController_sync: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody?: {
            content: {
                "application/json": components["schemas"]["MailboxDtosMailboxSyncRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseMailboxDtosMailboxSyncResponse"];
                };
            };
        };
    };
    MailboxController_approveSuggestion: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseMailboxDtosContactCaptureSuggestionResponse"];
                };
            };
        };
    };
    MailboxController_dismissSuggestion: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseMailboxDtosContactCaptureSuggestionResponse"];
                };
            };
        };
    };
    OrganizationController_list: {
        parameters: {
            query?: {
                type?: "PROSPECT" | "CUSTOMER" | "PARTNER" | "VENDOR" | "COMPETITOR" | "OTHER";
                industry?: string;
                territory?: string;
                ownerId?: string;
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
                    "application/json": components["schemas"]["ApiResponseListOrganizationDto"];
                };
            };
        };
    };
    OrganizationController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OrganizationCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOrganizationDto"];
                };
            };
        };
    };
    AccountMergeController_merge: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AccountMergeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAccountMergeResult"];
                };
            };
        };
    };
    PartnerOnboardingController_listPartners: {
        parameters: {
            query?: {
                status?: "PENDING" | "ACTIVE" | "SUSPENDED" | "OFFBOARDED";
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
                    "application/json": components["schemas"]["ApiResponseListPartnerOnboardingDtosPartnerAccountResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_onboardPartner: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PartnerOnboardingDtosOnboardPartnerRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePartnerOnboardingDtosPartnerAccountResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_getPartner: {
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
                    "application/json": components["schemas"]["ApiResponsePartnerOnboardingDtosPartnerAccountResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_checkAccess: {
        parameters: {
            query: {
                customerOrganizationId: number;
                priceListId?: string;
            };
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
                    "application/json": components["schemas"]["ApiResponsePartnerOnboardingDtosPartnerAccessCheckResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_listScopedAccounts: {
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
                    "application/json": components["schemas"]["ApiResponseListPartnerOnboardingDtosPartnerAccountScopeResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_assignScope: {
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
                "application/json": components["schemas"]["PartnerOnboardingDtosAssignPartnerScopeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePartnerOnboardingDtosPartnerAccountScopeResponse"];
                };
            };
        };
    };
    PartnerOnboardingController_updateStatus: {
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
                "application/json": components["schemas"]["PartnerOnboardingDtosUpdatePartnerStatusRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePartnerOnboardingDtosPartnerAccountResponse"];
                };
            };
        };
    };
    OrganizationController_search: {
        parameters: {
            query: {
                q: string;
                industry?: string;
                territory?: string;
                ownerId?: string;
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
                    "application/json": components["schemas"]["ApiResponseListOrganizationDto"];
                };
            };
        };
    };
    TerritoryAssignmentController_listRules: {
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
                    "application/json": components["schemas"]["ApiResponseListTerritoryRuleResponse"];
                };
            };
        };
    };
    TerritoryAssignmentController_createRule: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["TerritoryRuleRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseTerritoryRuleResponse"];
                };
            };
        };
    };
    OrganizationController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseOrganizationDto"];
                };
            };
        };
    };
    OrganizationController_update: {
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
                "application/json": components["schemas"]["OrganizationUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseOrganizationDto"];
                };
            };
        };
    };
    OrganizationController_delete: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    OrganizationController_getContacts: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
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
                    "application/json": components["schemas"]["ApiResponseListContactDto"];
                };
            };
        };
    };
    DuplicateCandidateController_organizationCandidates: {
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
                    "application/json": components["schemas"]["ApiResponseListDuplicateCandidateDto"];
                };
            };
        };
    };
    OrganizationController_unavailableHierarchy: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    OrganizationController_unavailableParent: {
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
                    "application/json": components["schemas"]["ApiResponseVoid"];
                };
            };
        };
    };
    TerritoryAssignmentController_getSegment: {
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
                    "application/json": components["schemas"]["ApiResponseOrganizationSegmentResponse"];
                };
            };
        };
    };
    TerritoryAssignmentController_assign: {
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
                    "application/json": components["schemas"]["ApiResponseOrganizationSegmentResponse"];
                };
            };
        };
    };
    FactController_proposeOrganization: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProposeFactRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    FactController_listOrganizationProposals: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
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
                    "application/json": components["schemas"]["ApiResponseListFactResponse"];
                };
            };
        };
    };
    FactController_acceptOrganization: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
                factId: number;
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
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    FactController_dismissOrganization: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                subjectId: number;
                factId: number;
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
                    "application/json": components["schemas"]["ApiResponseFactResponse"];
                };
            };
        };
    };
    PlaybookController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PlaybookCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePlaybookDto"];
                };
            };
        };
    };
    PlaybookController_getById: {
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
                    "application/json": components["schemas"]["ApiResponsePlaybookDto"];
                };
            };
        };
    };
    PlaybookController_update: {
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
                "application/json": components["schemas"]["PlaybookUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePlaybookDto"];
                };
            };
        };
    };
    PlaybookController_addStep: {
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
                "application/json": components["schemas"]["PlaybookStepWriteRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePlaybookDto"];
                };
            };
        };
    };
    PlaybookController_nextStep: {
        parameters: {
            query?: {
                stage?: string;
                completedStepIds?: string;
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
                    "application/json": components["schemas"]["ApiResponsePlaybookNextStepResponse"];
                };
            };
        };
    };
    PlaybookController_updateStep: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                id: number;
                stepId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PlaybookStepWriteRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePlaybookDto"];
                };
            };
        };
    };
    RetentionController_holds: {
        parameters: {
            query?: {
                tenant?: string;
                active?: boolean;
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
                    "application/json": components["schemas"]["ApiResponseListLegalHoldResponse"];
                };
            };
        };
    };
    RetentionController_placeHold: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LegalHoldRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLegalHoldResponse"];
                };
            };
        };
    };
    RetentionController_releaseHold: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                holdId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LegalHoldReleaseRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLegalHoldResponse"];
                };
            };
        };
    };
    RetentionController_policies: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseListRetentionPolicyResponse"];
                };
            };
        };
    };
    RetentionController_setPolicy: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                recordType: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["RetentionPolicyRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseRetentionPolicyResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_archive: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                recordType: string;
                recordId: string;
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
                    "application/json": components["schemas"]["ApiResponseArchivePurgeSuppressionDtosRecordArchiveResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_purge: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                recordType: string;
                recordId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ArchivePurgeSuppressionDtosRecordPurgeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseArchivePurgeSuppressionDtosRecordPurgeResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_restore: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path: {
                recordType: string;
                recordId: string;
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
                    "application/json": components["schemas"]["ApiResponseArchivePurgeSuppressionDtosRecordArchiveResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_listSuppressedContacts: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseListArchivePurgeSuppressionDtosSuppressedContactResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_suppressContact: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ArchivePurgeSuppressionDtosSuppressContactRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseArchivePurgeSuppressionDtosSuppressedContactResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_listSuppressedDomains: {
        parameters: {
            query?: {
                tenant?: string;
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
                    "application/json": components["schemas"]["ApiResponseListArchivePurgeSuppressionDtosSuppressedDomainResponse"];
                };
            };
        };
    };
    ArchivePurgeSuppressionController_suppressDomain: {
        parameters: {
            query?: {
                tenant?: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ArchivePurgeSuppressionDtosSuppressDomainRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseArchivePurgeSuppressionDtosSuppressedDomainResponse"];
                };
            };
        };
    };
    SavedViewController_list: {
        parameters: {
            query: {
                tenant: string;
                entity: "ORGANIZATION" | "CONTACT" | "DEAL";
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
                    "application/json": components["schemas"]["ApiResponseListSavedViewResponse"];
                };
            };
        };
    };
    SavedViewController_create: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SavedViewCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSavedViewResponse"];
                };
            };
        };
    };
    SavedViewController_get: {
        parameters: {
            query: {
                tenant: string;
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
                    "application/json": components["schemas"]["ApiResponseSavedViewResponse"];
                };
            };
        };
    };
    SavedViewController_update: {
        parameters: {
            query: {
                tenant: string;
            };
            header?: never;
            path: {
                id: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SavedViewUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSavedViewResponse"];
                };
            };
        };
    };
    SavedViewController_delete: {
        parameters: {
            query: {
                tenant: string;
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
            204: {
                headers: {
                    [name: string]: unknown;
                };
                content?: never;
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
export const pathsApiV1ActivitiesGetParametersQueryTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/activities"]["get"]["parameters"]["query"]["type"]> = ["NOTE", "TASK", "EMAIL", "MEETING"];
export const pathsApiV1ContactsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/contacts"]["get"]["parameters"]["query"]["status"]> = ["ACTIVE", "INACTIVE", "DO_NOT_CONTACT", "ARCHIVED"];
export const pathsApiV1DealRegistrationsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/deal-registrations"]["get"]["parameters"]["query"]["status"]> = ["SUBMITTED", "CONFLICT_FLAGGED", "APPROVED", "REJECTED"];
export const pathsApiV1DealsGetParametersQueryStageValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/deals"]["get"]["parameters"]["query"]["stage"]> = ["PROSPECTING", "QUALIFICATION", "NEEDS_ANALYSIS", "PROPOSAL", "NEGOTIATION", "WON", "LOST"];
export const pathsApiV1FieldDefinitionsGetParametersQueryEntityValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/field-definitions"]["get"]["parameters"]["query"]["entity"]> = ["ORGANIZATION", "CONTACT", "DEAL"];
export const pathsApiV1LeadsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/leads"]["get"]["parameters"]["query"]["status"]> = ["NEW", "CONTACTED", "QUALIFIED", "UNQUALIFIED", "CONVERTED", "LOST"];
export const pathsApiV1LeadsGetParametersQueryPriorityValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/leads"]["get"]["parameters"]["query"]["priority"]> = ["LOW", "MEDIUM", "HIGH", "URGENT"];
export const pathsApiV1OrganizationsGetParametersQueryTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/organizations"]["get"]["parameters"]["query"]["type"]> = ["PROSPECT", "CUSTOMER", "PARTNER", "VENDOR", "COMPETITOR", "OTHER"];
export const pathsApiV1OrganizationsPartnersGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/organizations/partners"]["get"]["parameters"]["query"]["status"]> = ["PENDING", "ACTIVE", "SUSPENDED", "OFFBOARDED"];
export const pathsApiV1SavedViewsGetParametersQueryEntityValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/saved-views"]["get"]["parameters"]["query"]["entity"]> = ["ORGANIZATION", "CONTACT", "DEAL"];
export const activityCreateRequestTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ActivityCreateRequest"]["type"]> = ["NOTE", "TASK", "EMAIL", "MEETING"];
export const assignBuyingRoleRequestRoleValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["AssignBuyingRoleRequest"]["role"]> = ["DECISION_MAKER", "CHAMPION", "ECONOMIC_BUYER", "BILLING_CONTACT", "TECHNICAL_EVALUATOR", "BLOCKER"];
export const dealBuyingRoleDtoRoleValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DealBuyingRoleDto"]["role"]> = ["DECISION_MAKER", "CHAMPION", "ECONOMIC_BUYER", "BILLING_CONTACT", "TECHNICAL_EVALUATOR", "BLOCKER"];
export const dealDtoStageValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DealDto"]["stage"]> = ["PROSPECTING", "QUALIFICATION", "NEEDS_ANALYSIS", "PROPOSAL", "NEGOTIATION", "WON", "LOST"];
export const dealDtoTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["DealDto"]["type"]> = ["NEW_BUSINESS", "EXISTING_BUSINESS", "RENEWAL", "UPSELL", "CROSS_SELL"];
export const evidenceRequestKindValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["EvidenceRequest"]["kind"]> = ["EXACT_EMAIL_MATCH", "SYNCED_THREAD_REPLY", "SIGNATURE_BLOCK", "CITED_WEB_ANSWER"];
export const fieldDefinitionCreateRequestEntityValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["FieldDefinitionCreateRequest"]["entity"]> = ["ORGANIZATION", "CONTACT", "DEAL"];
export const fieldDefinitionCreateRequestTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["FieldDefinitionCreateRequest"]["type"]> = ["TEXT", "LONG_TEXT", "NUMBER", "DATE", "CHECKBOX", "SELECT", "URL", "EMAIL", "PHONE", "USER"];
export const leadDtoPriorityValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["LeadDto"]["priority"]> = ["LOW", "MEDIUM", "HIGH", "URGENT"];
export const leadDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["LeadDto"]["status"]> = ["NEW", "CONTACTED", "QUALIFIED", "UNQUALIFIED", "CONVERTED", "LOST"];
export const partnerOnboardingDtosUpdatePartnerStatusRequestStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PartnerOnboardingDtosUpdatePartnerStatusRequest"]["status"]> = ["PENDING", "ACTIVE", "SUSPENDED", "OFFBOARDED"];
export const pipelineSummaryDtoStageValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PipelineSummaryDto"]["stage"]> = ["PROSPECTING", "QUALIFICATION", "NEEDS_ANALYSIS", "PROPOSAL", "NEGOTIATION", "WON", "LOST"];
export const savedViewConditionOpValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SavedViewCondition"]["op"]> = ["EQ", "NEQ", "CONTAINS", "GT", "GTE", "LT", "LTE", "IS_EMPTY", "IS_NOT_EMPTY"];
export const savedViewCreateRequestEntityValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SavedViewCreateRequest"]["entity"]> = ["ORGANIZATION", "CONTACT", "DEAL"];
export const savedViewCreateRequestVisibilityValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SavedViewCreateRequest"]["visibility"]> = ["PRIVATE", "TENANT"];
export const savedViewSortDirectionValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SavedViewSort"]["direction"]> = ["ASC", "DESC"];
export const savedViewUpdateRequestVisibilityValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["SavedViewUpdateRequest"]["visibility"]> = ["PRIVATE", "TENANT"];
