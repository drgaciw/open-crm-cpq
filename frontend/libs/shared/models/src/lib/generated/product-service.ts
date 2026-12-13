// Generated from product-service.openapi.json by npm run contracts:generate.
export interface paths {
    "/api/v1/catalog/adoption/funnel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductAdoptionController_measureAdoptionFunnel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/adoption/retirement-proposal": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductAdoptionController_proposeRetirementReview"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/attribute-schemas/releases": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["AttributeSchemaReleaseController_pinRelease"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/attribute-schemas/releases/{releaseId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["AttributeSchemaReleaseController_getPinnedRelease"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/category-tree": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CategoryTreeController_tree"];
        put?: never;
        post: operations["CategoryTreeController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/category-tree/{nodeId}/attribute-schema": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CategoryTreeController_schema"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/category-tree/{nodeId}/attributes/{attributeId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["CategoryTreeController_assignAttribute"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_createFamily"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/legacy/migrate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_migrateLegacySingleSku"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/offers": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_createChannelOffer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/offers/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FamilyVariantOfferController_searchOffers"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/offers/select": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_selectOffer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/offers/{offerId}/withdraw": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_withdrawOffer"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/families/variants": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FamilyVariantOfferController_createVariant"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/impact/adoption-funnel": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductChangeImpactController_evaluateAdoptionFunnel"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/impact/launch-readiness": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductChangeImpactController_evaluateLaunchReadiness"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/impact/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductChangeImpactController_previewChangeImpact"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/launch-readiness/drift": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LaunchReadinessController_handleDigestDrift"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/launch-readiness/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LaunchReadinessController_evaluateScope"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/launch-readiness/promote": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LaunchReadinessController_promoteRelease"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/launch-readiness/releases/{releaseId}/verdicts": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["LaunchReadinessController_listVerdictHistory"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/launch-readiness/verify-binding": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["LaunchReadinessController_verifyVerdictBinding"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/proposals/intake": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductPilotController_submitIntake"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/proposals/{proposalId}/guaranteed-quote-check": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductPilotController_evaluateGuaranteedQuote"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/proposals/{proposalId}/pilot": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductPilotController_launchPilot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/proposals/{proposalId}/scale": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductPilotController_approveScale"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/publish": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["CatalogController_publish"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/seller/products": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellerCatalogController_searchSellerCatalog"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/seller/products/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellerCatalogController_getProductLean"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/supplier-feeds/apply-draft": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SupplierFeedController_applyToDraft"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/supplier-feeds/preview": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SupplierFeedController_previewFeed"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/latest": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_latest"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/latest/products": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_latestProducts"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/{versionId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_getVersion"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/{versionId}/pin": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_resolvePin"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/{versionId}/products": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_products"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/catalog/versions/{versionId}/products/{productId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["CatalogController_product"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configuration/rules": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationRuleController_list"];
        put?: never;
        post: operations["ConfigurationRuleController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configuration/rules/product/{productId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationRuleController_getByProduct"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configuration/rules/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ConfigurationRuleController_getById"];
        put: operations["ConfigurationRuleController_update"];
        post?: never;
        delete: operations["ConfigurationRuleController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/configuration/validate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ConfigurationRuleController_validate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/model-versions/active": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ModelVersionController_active"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/model-versions/{versionId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ModelVersionController_get"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/model-versions/{versionId}/activations": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ModelVersionController_activate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/model-versions/{versionId}/tags": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ModelVersionController_tag"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-attributes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductAttributeController_listAttributes"];
        put?: never;
        post: operations["ProductAttributeController_createAttribute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-attributes/products/{productId}/values": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductAttributeController_getAttributeValues"];
        put?: never;
        post: operations["ProductAttributeController_setAttributeValue"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-attributes/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductAttributeController_getAttribute"];
        put?: never;
        post?: never;
        delete: operations["ProductAttributeController_deleteAttribute"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductBundleController_list"];
        put?: never;
        post: operations["ProductBundleController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/product/{productId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductBundleController_getByProductId"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/snapshots/freeze": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["FrozenBundleSnapshotController_freezeSnapshot"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/snapshots/{releaseVersion}/{rootProductId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["FrozenBundleSnapshotController_resolveFrozenRelease"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/{bundleId}/items/{itemId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["ProductBundleController_updateItem"];
        post?: never;
        delete: operations["ProductBundleController_removeItem"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductBundleController_getById"];
        put: operations["ProductBundleController_update"];
        post?: never;
        delete: operations["ProductBundleController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/{id}/items": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductBundleController_addItem"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/{id}/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["BundleStructureController_resolve"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-bundles/{id}/structure": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["BundleStructureController_compose"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-eligibility": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductRelationshipController_listEligibility"];
        put?: never;
        post: operations["ProductRelationshipController_createEligibility"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-options/groups": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductOptionController_createGroup"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-options/groups/product/{productId}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductOptionController_getGroupsByProduct"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-options/groups/{groupId}/options": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductOptionController_addOption"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-options/groups/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductOptionController_getGroup"];
        put?: never;
        post?: never;
        delete: operations["ProductOptionController_deleteGroup"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductRelationshipController_listRelationships"];
        put?: never;
        post: operations["ProductRelationshipController_createRelationship"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships/{id}/activate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductRelationshipController_activateRelationship"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships/{id}/dispute-audit": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductRelationshipController_getDisputeAudit"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships/{id}/disputes": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductRelationshipController_openDispute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships/{id}/resolve": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductRelationshipController_resolveDispute"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/product-relationships/{id}/retire": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductRelationshipController_retireRelationship"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductController_list"];
        put?: never;
        post: operations["ProductController_create"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/eligibility/evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ScopedEligibilityController_evaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/eligibility/re-evaluate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ScopedEligibilityController_reEvaluate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/eligibility/rules": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ScopedEligibilityController_listRules"];
        put?: never;
        post: operations["ScopedEligibilityController_createRule"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/eligibility/rules/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["ScopedEligibilityController_updateRule"];
        post?: never;
        delete: operations["ScopedEligibilityController_deleteRule"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/search": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductController_search"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/sku/{sku}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductController_getBySku"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductController_getById"];
        put: operations["ProductController_update"];
        post?: never;
        delete: operations["ProductController_delete"];
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/activate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductController_activate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/deprecate": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductController_deprecate"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/retire": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["ProductController_retire"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/retire-with-record": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put?: never;
        post: operations["SellPermissionController_retireWithRecord"];
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/retirement-record": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellPermissionController_getRetirementRecord"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{id}/sell-permissions": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["SellPermissionController_adminPreview"];
        put: operations["SellPermissionController_upsertPermission"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{productId}/attribute-schema": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductCategoryNodeController_schema"];
        put?: never;
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{productId}/category-node": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get?: never;
        put: operations["ProductCategoryNodeController_place"];
        post?: never;
        delete?: never;
        options?: never;
        head?: never;
        patch?: never;
        trace?: never;
    };
    "/api/v1/products/{productId}/classification": {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        get: operations["ProductClassificationController_get"];
        put: operations["ProductClassificationController_classify"];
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
        ActivateVersionRequest: {
            environment: string;
        };
        ActiveVersionDto: {
            /** Format: date-time */
            activatedAt?: string | null;
            activatedBy?: string | null;
            environment?: string | null;
            version?: components["schemas"]["ModelVersionDto"] | null;
        };
        AdoptionDtosAdoptionEvent: {
            cohortKey?: string | null;
            eventId?: string | null;
            missingDataCategory?: string | null;
            /** Format: date-time */
            occurredAt?: string | null;
            /** Format: date-time */
            receivedAt?: string | null;
            sessionKey?: string | null;
            /** @enum {string|null} */
            stage?: "START" | "CONFIGURE" | "QUOTE" | "ACCEPT" | "ACTIVATE" | null;
        };
        AdoptionDtosAdoptionFunnelRequest: {
            events?: components["schemas"]["AdoptionDtosAdoptionEvent"][] | null;
            offerSku?: string | null;
            releaseId?: string | null;
        };
        AdoptionDtosAdoptionFunnelResultDto: {
            acceptToActivatePercent?: number | null;
            cohortCounts?: {
                [key: string]: number;
            } | null;
            /** Format: int64 */
            maxLateArrivalLagSeconds?: number;
            missingDataByCategory?: {
                [key: string]: number;
            } | null;
            /** Format: int32 */
            missingDataCategoryCount?: number;
            offerSku?: string | null;
            quoteToAcceptPercent?: number | null;
            releaseId?: string | null;
            /** Format: int32 */
            uniqueAccepts?: number;
            /** Format: int32 */
            uniqueActivations?: number;
            /** Format: int32 */
            uniqueConfigurations?: number;
            /** Format: int32 */
            uniqueQuotes?: number;
            /** Format: int32 */
            uniqueStarts?: number;
        };
        AdoptionDtosRenewalContractImpact: {
            accountId?: string | null;
            annualValue?: number | null;
            contractId?: string | null;
            currency?: string | null;
            holdReasonCode?: string | null;
            mappingContested?: boolean;
            /** Format: date */
            renewalDate?: string | null;
            renewalPermitted?: boolean;
        };
        AdoptionDtosRetirementProposalRequest: {
            eligibleSuccessors?: string[] | null;
            observedAdoptionPercent?: number | null;
            offerSku?: string | null;
            /** @enum {string|null} */
            proposalAction?: "FIX" | "PROMOTE" | "MIGRATE" | "SUNSET" | null;
            releaseId?: string | null;
            targetAdoptionPercent?: number | null;
            upcomingRenewals?: components["schemas"]["AdoptionDtosRenewalContractImpact"][] | null;
        };
        AdoptionDtosRetirementProposalResultDto: {
            contestedMappingHolds?: components["schemas"]["AdoptionDtosRenewalContractImpact"][] | null;
            dedupKey?: string | null;
            eligibleSuccessors?: string[] | null;
            existingAgreementsPreserved?: boolean;
            idempotentReplay?: boolean;
            /** Format: int32 */
            migrationJobsCreated?: number;
            orderedRenewals?: components["schemas"]["AdoptionDtosRenewalContractImpact"][] | null;
            productLifecycleMutated?: boolean;
            /** @enum {string|null} */
            proposalAction?: "FIX" | "PROMOTE" | "MIGRATE" | "SUNSET" | null;
            /** Format: int64 */
            proposalId?: number | null;
        };
        ApiResponseActiveVersionDto: {
            data?: components["schemas"]["ActiveVersionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAdoptionDtosAdoptionFunnelResultDto: {
            data?: components["schemas"]["AdoptionDtosAdoptionFunnelResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAdoptionDtosRetirementProposalResultDto: {
            data?: components["schemas"]["AdoptionDtosRetirementProposalResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAttributeSchemaDto: {
            data?: components["schemas"]["AttributeSchemaDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseAttributeValueDto: {
            data?: components["schemas"]["AttributeValueDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCatalogPinDto: {
            data?: components["schemas"]["CatalogPinDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCatalogVersionDto: {
            data?: components["schemas"]["CatalogVersionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseCategoryNodeDto: {
            data?: components["schemas"]["CategoryNodeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseChangeImpactDtosChangeImpactPreviewDto: {
            data?: components["schemas"]["ChangeImpactDtosChangeImpactPreviewDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseChangeImpactDtosFunnelAdoptionResultDto: {
            data?: components["schemas"]["ChangeImpactDtosFunnelAdoptionResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseChangeImpactDtosLaunchReadinessResultDto: {
            data?: components["schemas"]["ChangeImpactDtosLaunchReadinessResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseConfigurationRuleDto: {
            data?: components["schemas"]["ConfigurationRuleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFamilyOfferDtosChannelOfferDto: {
            data?: components["schemas"]["FamilyOfferDtosChannelOfferDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFamilyOfferDtosLegacyMigrationResultDto: {
            data?: components["schemas"]["FamilyOfferDtosLegacyMigrationResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFamilyOfferDtosOfferSelectionResultDto: {
            data?: components["schemas"]["FamilyOfferDtosOfferSelectionResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFamilyOfferDtosProductFamilyDto: {
            data?: components["schemas"]["FamilyOfferDtosProductFamilyDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFamilyOfferDtosSellableVariantDto: {
            data?: components["schemas"]["FamilyOfferDtosSellableVariantDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseFrozenBundleDtosFrozenBundleSnapshotDto: {
            data?: components["schemas"]["FrozenBundleDtosFrozenBundleSnapshotDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLaunchReadinessDtosDriftInvalidationResultDto: {
            data?: components["schemas"]["LaunchReadinessDtosDriftInvalidationResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLaunchReadinessDtosPromotionResultDto: {
            data?: components["schemas"]["LaunchReadinessDtosPromotionResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLaunchReadinessDtosScopeReadinessEvaluationDto: {
            data?: components["schemas"]["LaunchReadinessDtosScopeReadinessEvaluationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseLaunchReadinessDtosVerdictBindingCheckDto: {
            data?: components["schemas"]["LaunchReadinessDtosVerdictBindingCheckDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListAttributeValueDto: {
            data?: components["schemas"]["AttributeValueDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListCategoryNodeDto: {
            data?: components["schemas"]["CategoryNodeDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListConfigurationRuleDto: {
            data?: components["schemas"]["ConfigurationRuleDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListFamilyOfferDtosChannelOfferDto: {
            data?: components["schemas"]["FamilyOfferDtosChannelOfferDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListLaunchReadinessDtosVerdictAuditDto: {
            data?: components["schemas"]["LaunchReadinessDtosVerdictAuditDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListProductBundleDto: {
            data?: components["schemas"]["ProductBundleDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListProductOptionGroupDto: {
            data?: components["schemas"]["ProductOptionGroupDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListProductRelationshipDtosDisputeAuditResponse: {
            data?: components["schemas"]["ProductRelationshipDtosDisputeAuditResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListProductRelationshipDtosProductEligibilityResponse: {
            data?: components["schemas"]["ProductRelationshipDtosProductEligibilityResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListProductRelationshipDtosProductRelationshipResponse: {
            data?: components["schemas"]["ProductRelationshipDtosProductRelationshipResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListPublishedProductDto: {
            data?: components["schemas"]["PublishedProductDto"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListScopedEligibilityDtosRuleResponse: {
            data?: components["schemas"]["ScopedEligibilityDtosRuleResponse"][];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseListString: {
            data?: string[];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseModelVersionDto: {
            data?: components["schemas"]["ModelVersionDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageConfigurationRuleDto: {
            data?: components["schemas"]["PageConfigurationRuleDto"];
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
        ApiResponsePageProductAttributeDto: {
            data?: components["schemas"]["PageProductAttributeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageProductBundleDto: {
            data?: components["schemas"]["PageProductBundleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePageProductDto: {
            data?: components["schemas"]["PageProductDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePilotDtosGuaranteedQuoteCheckResult: {
            data?: components["schemas"]["PilotDtosGuaranteedQuoteCheckResult"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePilotDtosPilotLaunchResultDto: {
            data?: components["schemas"]["PilotDtosPilotLaunchResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePilotDtosProposalDto: {
            data?: components["schemas"]["PilotDtosProposalDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductAttributeDto: {
            data?: components["schemas"]["ProductAttributeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductBundleDto: {
            data?: components["schemas"]["ProductBundleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductCategoryNodeDto: {
            data?: components["schemas"]["ProductCategoryNodeDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductClassificationDto: {
            data?: components["schemas"]["ProductClassificationDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductDto: {
            data?: components["schemas"]["ProductDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductOptionGroupDto: {
            data?: components["schemas"]["ProductOptionGroupDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductRelationshipDtosProductEligibilityResponse: {
            data?: components["schemas"]["ProductRelationshipDtosProductEligibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseProductRelationshipDtosProductRelationshipResponse: {
            data?: components["schemas"]["ProductRelationshipDtosProductRelationshipResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponsePublishedProductDto: {
            data?: components["schemas"]["PublishedProductDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseResolvedBundleDto: {
            data?: components["schemas"]["ResolvedBundleDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseScopedEligibilityDtosEvaluateEligibilityResponse: {
            data?: components["schemas"]["ScopedEligibilityDtosEvaluateEligibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseScopedEligibilityDtosReEvaluateEligibilityResponse: {
            data?: components["schemas"]["ScopedEligibilityDtosReEvaluateEligibilityResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseScopedEligibilityDtosRuleResponse: {
            data?: components["schemas"]["ScopedEligibilityDtosRuleResponse"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSellPermissionDtosAdminSellPermissionPreviewDto: {
            data?: components["schemas"]["SellPermissionDtosAdminSellPermissionPreviewDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSellPermissionDtosRetirementRecordDto: {
            data?: components["schemas"]["SellPermissionDtosRetirementRecordDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSellerReadDtosSellerCatalogPageDto: {
            data?: components["schemas"]["SellerReadDtosSellerCatalogPageDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSupplierFeedDtosFeedApplyResultDto: {
            data?: components["schemas"]["SupplierFeedDtosFeedApplyResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseSupplierFeedDtosFeedPreviewResultDto: {
            data?: components["schemas"]["SupplierFeedDtosFeedPreviewResultDto"];
            errorCode?: string;
            errors?: string[];
            message?: string;
            pagination?: components["schemas"]["ApiResponsePageInfo"];
            success: boolean;
            /** Format: date-time */
            timestamp: string;
            traceId?: string;
        };
        ApiResponseVersionedSchemaDtosResolvedAttributeSchemaDto: {
            data?: components["schemas"]["VersionedSchemaDtosResolvedAttributeSchemaDto"];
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
        AttributeCreateRequest: {
            /** @enum {string} */
            dataType: "STRING" | "NUMBER" | "BOOLEAN" | "DATE" | "ENUM" | "MONEY";
            defaultValue?: string | null;
            displayName?: string | null;
            enumValues?: string | null;
            name: string;
            required?: boolean;
            /** Format: int32 */
            sortOrder?: number;
            validationRegex?: string | null;
        };
        AttributeSchemaDto: {
            attributes?: components["schemas"]["AttributeSchemaDtoEntry"][];
            /** Format: int64 */
            categoryNodeId?: number;
            /** Format: int64 */
            productId?: number;
        };
        AttributeSchemaDtoEntry: {
            attribute?: components["schemas"]["ProductAttributeDto"];
            /** Format: int64 */
            categoryNodeId?: number;
        };
        AttributeValueDto: {
            /** Format: int64 */
            attributeId?: number;
            attributeName?: string;
            /** Format: int64 */
            id?: number;
            /** Format: int64 */
            productId?: number;
            uuid?: string;
            value?: string;
        };
        AttributeValueSetRequest: {
            /** Format: int64 */
            attributeId: number;
            value?: string | null;
        };
        BundleItemCreateRequest: {
            optional?: boolean;
            /** Format: int64 */
            productId: number;
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sortOrder?: number;
        };
        BundleItemDto: {
            /** Format: int64 */
            id?: number;
            optional?: boolean;
            /** Format: int64 */
            productId?: number;
            /** Format: int32 */
            quantity?: number;
            /** Format: int32 */
            sortOrder?: number;
            uuid?: string;
        };
        BundleItemUpdateRequest: {
            optional: boolean;
            /** Format: int32 */
            quantity: number;
            /** Format: int32 */
            sortOrder: number;
        };
        CatalogPinDto: {
            /** Format: int32 */
            productCount?: number;
            /** Format: date-time */
            publishedAt?: string;
            resolvable?: boolean;
            versionId?: string;
            /** Format: int32 */
            versionNumber?: number;
        };
        CatalogVersionDto: {
            /** Format: int32 */
            productCount?: number;
            /** Format: date-time */
            publishedAt?: string;
            publishedBy?: string;
            tenantId?: string;
            versionId?: string;
            /** Format: int32 */
            versionNumber?: number;
        };
        CategoryNodeCreateRequest: {
            name: string;
            /** Format: int64 */
            parentId?: number | null;
        };
        CategoryNodeDto: {
            children?: components["schemas"]["CategoryNodeDto"][] | null;
            /** Format: int64 */
            id?: number | null;
            name?: string | null;
            /** Format: int64 */
            parentId?: number | null;
        };
        ChangeImpactDtosAffectedParentPath: {
            bundleName?: string | null;
            pathSkus?: string[] | null;
        };
        ChangeImpactDtosChangeImpactPreviewDto: {
            activeRelease?: string | null;
            blockReason?: string | null;
            candidateRelease?: string | null;
            changeKind?: string | null;
            coverageComplete?: boolean;
            dependentRulesAndBooks?: string[] | null;
            /** Format: int32 */
            distinctSubscriptionCount?: number | null;
            exposureGroups?: components["schemas"]["ChangeImpactDtosCurrencyExposureGroup"][] | null;
            exposureKnown?: boolean;
            liveRecordsMutated?: boolean;
            parentPaths?: components["schemas"]["ChangeImpactDtosAffectedParentPath"][] | null;
            pipelineExposureByCurrency?: {
                [key: string]: number;
            } | null;
            pipelineItems?: components["schemas"]["ChangeImpactDtosOfferImpactItem"][] | null;
            recurringRevenueByCurrency?: {
                [key: string]: number;
            } | null;
            retirementBlocked?: boolean;
            targetSku?: string | null;
            unavailableSources?: components["schemas"]["ChangeImpactDtosSourceFreshness"][] | null;
        };
        ChangeImpactDtosChangeImpactPreviewRequest: {
            activeRelease?: string | null;
            callerRole?: string | null;
            candidateRelease?: string | null;
            changeKind?: string | null;
            dataSources?: components["schemas"]["ChangeImpactDtosSourceFreshness"][] | null;
            dependentRulesAndBooks?: string[] | null;
            installedSubscriptions?: components["schemas"]["ChangeImpactDtosInstalledSubscriptionExposure"][] | null;
            parentPaths?: components["schemas"]["ChangeImpactDtosAffectedParentPath"][] | null;
            pipelineOffers?: components["schemas"]["ChangeImpactDtosPipelineOfferExposure"][] | null;
            retirementAction?: boolean;
            targetSku?: string | null;
        };
        ChangeImpactDtosCurrencyExposureGroup: {
            currency?: string | null;
            /** Format: int32 */
            distinctSubscriptionCount?: number;
            effectiveWindow?: string | null;
            /** Format: int32 */
            guaranteedProposalCount?: number;
            /** Format: int32 */
            openDraftCount?: number;
            owner?: string | null;
            pipelineTotal?: number | null;
            recurringRevenueTotal?: number | null;
            remediation?: string | null;
        };
        ChangeImpactDtosDiscrepancyRecordDto: {
            approvalSatisfied?: boolean;
            detail?: string | null;
            discrepancyCode?: string | null;
            marketScope?: string | null;
            priceBookCreated?: boolean;
            productOwner?: string | null;
            releaseId?: string | null;
            sourceReference?: string | null;
        };
        ChangeImpactDtosDocumentExcerptClaim: {
            approvedDocument?: boolean;
            claimedCurrency?: string | null;
            excerptText?: string | null;
            sourceReference?: string | null;
        };
        ChangeImpactDtosFunnelAdoptionResultDto: {
            acceptToActivatePercent?: number | null;
            automaticRolloutTriggered?: boolean;
            automaticSunsetTriggered?: boolean;
            /** Format: int32 */
            duplicateEventsIgnored?: number;
            hasLateData?: boolean;
            missingDataIndicators?: string[] | null;
            proposals?: components["schemas"]["ChangeImpactDtosReviewProposalDto"][] | null;
            quoteToAcceptPercent?: number | null;
            releaseId?: string | null;
            /** Format: int32 */
            uniqueAccepts?: number;
            /** Format: int32 */
            uniqueActivations?: number;
            /** Format: int32 */
            uniqueConfigurations?: number;
            /** Format: int32 */
            uniqueQuotes?: number;
            /** Format: int32 */
            uniqueStarts?: number;
        };
        ChangeImpactDtosFunnelEvaluationRequest: {
            events?: components["schemas"]["ChangeImpactDtosFunnelEvent"][] | null;
            missingDataSources?: string[] | null;
            releaseId?: string | null;
        };
        ChangeImpactDtosFunnelEvent: {
            actorOrDealKey?: string | null;
            eventId?: string | null;
            lateArrival?: boolean;
            /** Format: date-time */
            occurredAt?: string | null;
            /** @enum {string|null} */
            stage?: "START" | "CONFIGURE" | "QUOTE" | "ACCEPT" | "ACTIVATE" | null;
        };
        ChangeImpactDtosInstalledSubscriptionExposure: {
            accountId?: string | null;
            annualAmount?: number | null;
            currency?: string | null;
            effectiveWindow?: string | null;
            matchedPathSkus?: string[] | null;
            owner?: string | null;
            subscriptionId?: string | null;
        };
        ChangeImpactDtosLaunchReadinessRequest: {
            productOwner?: string | null;
            /** Format: int32 */
            proposalRankScore?: number;
            releaseId?: string | null;
            scopes?: components["schemas"]["ChangeImpactDtosReleaseScopeGateInput"][] | null;
        };
        ChangeImpactDtosLaunchReadinessResultDto: {
            blockers?: components["schemas"]["ChangeImpactDtosReleaseBlocker"][] | null;
            canProceed?: boolean;
            combinedReleaseBlocked?: boolean;
            discrepancies?: components["schemas"]["ChangeImpactDtosDiscrepancyRecordDto"][] | null;
            evaluatedScopes?: string[] | null;
            mandatoryChecksPassed?: boolean;
            /** Format: int32 */
            proposalRankScore?: number;
            releaseId?: string | null;
        };
        ChangeImpactDtosOfferImpactItem: {
            amount?: number | null;
            currency?: string | null;
            kind?: string | null;
            offerId?: string | null;
            owner?: string | null;
            status?: string | null;
        };
        ChangeImpactDtosPipelineOfferExposure: {
            amount?: number | null;
            currency?: string | null;
            effectiveWindow?: string | null;
            kind?: string | null;
            offerId?: string | null;
            owner?: string | null;
        };
        ChangeImpactDtosReleaseBlocker: {
            blockerCode?: string | null;
            detail?: string | null;
            marketScope?: string | null;
            responsibleOwner?: string | null;
        };
        ChangeImpactDtosReleaseScopeGateInput: {
            availableLocales?: string[] | null;
            contentOwner?: string | null;
            documentExcerpts?: components["schemas"]["ChangeImpactDtosDocumentExcerptClaim"][] | null;
            effectivePriceBookCurrencies?: string[] | null;
            marketScope?: string | null;
            pricingOwner?: string | null;
            releaseId?: string | null;
            requiredCurrency?: string | null;
            requiredLocale?: string | null;
        };
        ChangeImpactDtosReviewProposalDto: {
            autoRolloutEnabled?: boolean;
            autoSunsetEnabled?: boolean;
            proposalKey?: string | null;
            releaseId?: string | null;
            summary?: string | null;
        };
        ChangeImpactDtosSourceFreshness: {
            available?: boolean;
            /** Format: date-time */
            lastGoodAt?: string | null;
            sourceId?: string | null;
            unavailableReason?: string | null;
        };
        ChangeItem: {
            /** @enum {string|null} */
            change?: "ADDED" | "CHANGED" | "REMOVED" | null;
            itemId?: string | null;
        };
        ClassifyProductRequest: {
            countryOfOrigin: string;
            eccn: string;
            hsCode: string;
        };
        ComposeBundleRequest: {
            components: components["schemas"]["ComposeBundleRequestComponent"][];
            /** Format: int32 */
            maxItems?: number | null;
            /** Format: int32 */
            minItems?: number | null;
        };
        ComposeBundleRequestComponent: {
            catalogVersionId: string;
            /** Format: int32 */
            maxQuantity: number;
            /** Format: int32 */
            minQuantity: number;
            /** Format: int32 */
            quantity?: number | null;
            required: boolean;
            sku: string;
            /** Format: int32 */
            sortOrder?: number | null;
        };
        ConfigRuleCreateRequest: {
            conditionExpression?: string | null;
            description?: string | null;
            errorMessage?: string | null;
            name: string;
            /** Format: int32 */
            priority?: number;
            /** @enum {string} */
            ruleType: "REQUIRES" | "EXCLUDES" | "RECOMMENDS" | "DEFAULT" | "VALIDATES";
            /** Format: int64 */
            sourceProductId: number;
            /** @enum {string|null} */
            status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED" | null;
            /** Format: int64 */
            targetProductId?: number | null;
        };
        ConfigRuleUpdateRequest: {
            conditionExpression?: string | null;
            description?: string | null;
            errorMessage?: string | null;
            name: string;
            /** Format: int32 */
            priority: number;
            /** @enum {string} */
            ruleType: "REQUIRES" | "EXCLUDES" | "RECOMMENDS" | "DEFAULT" | "VALIDATES";
            /** @enum {string} */
            status: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
            /** Format: int64 */
            targetProductId?: number | null;
        };
        ConfigurationRuleDto: {
            conditionExpression?: string;
            /** Format: date-time */
            createdAt?: string;
            description?: string;
            errorMessage?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            /** Format: int32 */
            priority?: number;
            /** @enum {string} */
            ruleType?: "REQUIRES" | "EXCLUDES" | "RECOMMENDS" | "DEFAULT" | "VALIDATES";
            /** Format: int64 */
            sourceProductId?: number;
            status?: string;
            /** Format: int64 */
            targetProductId?: number;
            /** Format: date-time */
            updatedAt?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        FamilyOfferDtosChannelOfferDto: {
            assortment?: string | null;
            channel?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            fulfillmentIdentity?: string | null;
            /** Format: int64 */
            id?: number | null;
            localizedContent?: {
                [key: string]: string;
            } | null;
            market?: string | null;
            offerCode?: string | null;
            /** Format: int32 */
            offerVersion?: number;
            orderIdentifier?: string | null;
            priceBookRef?: string | null;
            requiresPartnerAuth?: boolean;
            sku?: string | null;
            status?: string | null;
            termCode?: string | null;
            /** Format: int64 */
            variantId?: number | null;
        };
        FamilyOfferDtosCreateChannelOfferRequest: {
            assortment?: string | null;
            authorizedPartnerAccounts?: string[] | null;
            channel?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            localizedContent?: {
                [key: string]: string;
            } | null;
            market?: string | null;
            offerCode?: string | null;
            priceBookRef?: string | null;
            requiresPartnerAuth?: boolean;
            termCode?: string | null;
            /** Format: int64 */
            variantId?: number | null;
        };
        FamilyOfferDtosCreateFamilyRequest: {
            commonSpecs?: {
                [key: string]: string;
            } | null;
            declaredAxes?: string[] | null;
            familyCode?: string | null;
            name?: string | null;
        };
        FamilyOfferDtosCreateVariantRequest: {
            axisValues?: {
                [key: string]: string;
            } | null;
            /** Format: int64 */
            familyId?: number | null;
            fulfillmentIdentity?: string | null;
            orderIdentifier?: string | null;
            sku?: string | null;
        };
        FamilyOfferDtosLegacyMigrationResultDto: {
            defaultOffer?: components["schemas"]["FamilyOfferDtosChannelOfferDto"] | null;
            family?: components["schemas"]["FamilyOfferDtosProductFamilyDto"] | null;
            idempotentReplay?: boolean;
            variant?: components["schemas"]["FamilyOfferDtosSellableVariantDto"] | null;
        };
        FamilyOfferDtosLegacyProductMigrationRequest: {
            defaultMarket?: string | null;
            defaultPriceBookRef?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            fulfillmentIdentity?: string | null;
            /** Format: int64 */
            legacyProductId?: number | null;
            name?: string | null;
            orderIdentifier?: string | null;
            sku?: string | null;
        };
        FamilyOfferDtosOfferSelectionRequest: {
            accountId?: string | null;
            /** Format: date */
            asOf?: string | null;
            channel?: string | null;
            /** Format: int64 */
            offerId?: number | null;
            /** Format: int32 */
            pinnedOfferVersion?: number | null;
            priorCommitment?: boolean;
        };
        FamilyOfferDtosOfferSelectionResultDto: {
            errorCode?: string | null;
            fulfillmentIdentity?: string | null;
            offer?: components["schemas"]["FamilyOfferDtosChannelOfferDto"] | null;
            orderIdentifier?: string | null;
            permitted?: boolean;
            priceBookRef?: string | null;
            /** Format: int32 */
            resolvedOfferVersion?: number;
        };
        FamilyOfferDtosProductFamilyDto: {
            commonSpecs?: {
                [key: string]: string;
            } | null;
            declaredAxes?: string[] | null;
            familyCode?: string | null;
            /** Format: int64 */
            id?: number | null;
            name?: string | null;
        };
        FamilyOfferDtosSellableVariantDto: {
            axisSignature?: string | null;
            axisValues?: {
                [key: string]: string;
            } | null;
            /** Format: int64 */
            familyId?: number | null;
            fulfillmentIdentity?: string | null;
            /** Format: int64 */
            id?: number | null;
            orderIdentifier?: string | null;
            sku?: string | null;
        };
        FamilyOfferDtosWithdrawOfferRequest: {
            /** Format: date */
            cutoffDate?: string | null;
        };
        FrozenBundleDtosBundleNodeSpec: {
            children?: components["schemas"]["FrozenBundleDtosBundleNodeSpec"][] | null;
            componentVersion?: string | null;
            /** Format: int32 */
            defaultQuantity?: number;
            /** Format: int32 */
            maxQuantity?: number;
            /** Format: int32 */
            minQuantity?: number;
            /** Format: int64 */
            productId?: number | null;
            /** Format: int32 */
            quantity?: number;
            required?: boolean;
            sku?: string | null;
        };
        FrozenBundleDtosFreezeBundleSnapshotRequest: {
            releaseVersion?: string | null;
            root?: components["schemas"]["FrozenBundleDtosBundleNodeSpec"] | null;
            /** Format: int64 */
            rootBundleId?: number | null;
        };
        FrozenBundleDtosFrozenBundleSnapshotDto: {
            effectiveQuantitiesBySku?: {
                [key: string]: number;
            } | null;
            /** Format: int32 */
            maxDepth?: number;
            releaseVersion?: string | null;
            root?: components["schemas"]["FrozenBundleDtosResolvedFrozenNode"] | null;
            /** Format: int64 */
            rootBundleId?: number | null;
            /** Format: int64 */
            rootProductId?: number | null;
            rootSku?: string | null;
            structureDigest?: string | null;
            /** Format: int32 */
            totalNodeCount?: number;
        };
        FrozenBundleDtosResolvedFrozenNode: {
            children?: components["schemas"]["FrozenBundleDtosResolvedFrozenNode"][] | null;
            componentVersion?: string | null;
            /** Format: int32 */
            defaultQuantity?: number;
            /** Format: int32 */
            effectiveQuantity?: number;
            /** Format: int32 */
            level?: number;
            /** Format: int32 */
            localQuantity?: number;
            /** Format: int32 */
            maxQuantity?: number;
            /** Format: int32 */
            minQuantity?: number;
            /** Format: int64 */
            productId?: number | null;
            required?: boolean;
            sku?: string | null;
        };
        LaunchReadinessDtosDriftInvalidationRequest: {
            affectedCheckCategories?: string[] | null;
            changeReason?: string | null;
            channel?: string | null;
            locale?: string | null;
            market?: string | null;
            newDigest?: string | null;
            priorDigest?: string | null;
            releaseId?: string | null;
            targetSku?: string | null;
        };
        LaunchReadinessDtosDriftInvalidationResultDto: {
            invalidationRecord?: components["schemas"]["LaunchReadinessDtosVerdictAuditDto"] | null;
            newDigest?: string | null;
            priorDigest?: string | null;
            priorVerdictInvalidated?: boolean;
            releaseId?: string | null;
            staleChecks?: components["schemas"]["LaunchReadinessDtosReadinessCheckResult"][] | null;
        };
        LaunchReadinessDtosPromoteScopesRequest: {
            /** Format: int32 */
            proposalScore?: number;
            proposerId?: string | null;
            releaseDigest?: string | null;
            releaseId?: string | null;
            reviewerId?: string | null;
            scopes?: components["schemas"]["LaunchReadinessDtosScopeReadinessRequest"][] | null;
        };
        LaunchReadinessDtosPromotionResultDto: {
            allBlockers?: components["schemas"]["LaunchReadinessDtosReadinessCheckResult"][] | null;
            atomicFailure?: boolean;
            promoted?: boolean;
            promotedScopes?: string[] | null;
            recordedVerdicts?: components["schemas"]["LaunchReadinessDtosVerdictAuditDto"][] | null;
            releaseDigest?: string | null;
            releaseId?: string | null;
            scopeEvaluations?: components["schemas"]["LaunchReadinessDtosScopeReadinessEvaluationDto"][] | null;
        };
        LaunchReadinessDtosReadinessCheckInput: {
            checkCategory?: string | null;
            evidenceLink?: string | null;
            justification?: string | null;
            mandatory?: boolean;
            ownerId?: string | null;
            /** @enum {string|null} */
            status?: "PASS" | "FAIL" | "MISSING" | "STALE" | "JUSTIFIED_NOT_APPLICABLE" | null;
        };
        LaunchReadinessDtosReadinessCheckResult: {
            boundDigest?: string | null;
            checkCategory?: string | null;
            evidenceLink?: string | null;
            justification?: string | null;
            mandatory?: boolean;
            ownerId?: string | null;
            scopeKey?: string | null;
            /** @enum {string|null} */
            status?: "PASS" | "FAIL" | "MISSING" | "STALE" | "JUSTIFIED_NOT_APPLICABLE" | null;
        };
        LaunchReadinessDtosScopeReadinessEvaluationDto: {
            blockingChecks?: components["schemas"]["LaunchReadinessDtosReadinessCheckResult"][] | null;
            channel?: string | null;
            checks?: components["schemas"]["LaunchReadinessDtosReadinessCheckResult"][] | null;
            completenessPercent?: number | null;
            locale?: string | null;
            mandatoryChecksPassed?: boolean;
            market?: string | null;
            /** Format: int32 */
            proposalScore?: number;
            releaseDigest?: string | null;
            releaseId?: string | null;
            scopeKey?: string | null;
            targetSku?: string | null;
        };
        LaunchReadinessDtosScopeReadinessRequest: {
            channel?: string | null;
            checks?: components["schemas"]["LaunchReadinessDtosReadinessCheckInput"][] | null;
            locale?: string | null;
            market?: string | null;
            /** Format: int32 */
            proposalScore?: number;
            releaseDigest?: string | null;
            releaseId?: string | null;
            targetSku?: string | null;
        };
        LaunchReadinessDtosVerdictAuditDto: {
            channel?: string | null;
            invalidatedByDigest?: string | null;
            locale?: string | null;
            market?: string | null;
            proposerId?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            releaseDigest?: string | null;
            releaseId?: string | null;
            reviewerId?: string | null;
            scopeKey?: string | null;
            verdictSignature?: string | null;
            /** @enum {string|null} */
            verdictStatus?: "APPROVED" | "REJECTED" | "INVALIDATED" | null;
        };
        LaunchReadinessDtosVerdictBindingCheckDto: {
            boundDigest?: string | null;
            boundScopeKey?: string | null;
            reasonCode?: string | null;
            valid?: boolean;
        };
        LaunchReadinessDtosVerifyVerdictBindingRequest: {
            expectedChannel?: string | null;
            expectedDigest?: string | null;
            expectedLocale?: string | null;
            expectedMarket?: string | null;
            releaseId?: string | null;
            verdictSignature?: string | null;
        };
        ModelVersionDto: {
            artefactKey?: string | null;
            /** @enum {string|null} */
            artefactType?: "CATALOG" | "RULE_SET" | "PRICING_PROCEDURE" | "POLICY" | null;
            changeSet?: components["schemas"]["ChangeItem"][] | null;
            changeSummary?: string | null;
            contentHash?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            createdBy?: string | null;
            ownerVersionRef?: string | null;
            tags?: string[] | null;
            versionId?: string | null;
            versionTag?: string | null;
        };
        OptionCreateRequest: {
            /** @enum {string|null} */
            adjustmentType?: "ABSOLUTE" | "PERCENTAGE" | null;
            defaultOption?: boolean;
            description?: string | null;
            name: string;
            priceAdjustment?: number | null;
            /** Format: int64 */
            productId?: number | null;
            /** Format: int32 */
            sortOrder?: number | null;
        };
        OptionGroupCreateRequest: {
            description?: string | null;
            /** Format: int32 */
            maxSelections?: number | null;
            /** Format: int32 */
            minSelections?: number;
            name: string;
            /** Format: int64 */
            productId: number;
            /** @enum {string} */
            selectionType: "SINGLE" | "MULTIPLE" | "REQUIRED_SINGLE";
            /** Format: int32 */
            sortOrder?: number | null;
        };
        PageConfigurationRuleDto: {
            content?: components["schemas"]["ConfigurationRuleDto"][];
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
        PageProductAttributeDto: {
            content?: components["schemas"]["ProductAttributeDto"][];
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
        PageProductBundleDto: {
            content?: components["schemas"]["ProductBundleDto"][];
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
        PageProductDto: {
            content?: components["schemas"]["ProductDto"][];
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
        PilotDtosGuaranteedQuoteCheckRequest: {
            accountId?: string | null;
            /** Format: date */
            asOf?: string | null;
            quoteId?: string | null;
            /** Format: date */
            quotePriceGuaranteeEndDate?: string | null;
        };
        PilotDtosGuaranteedQuoteCheckResult: {
            detail?: string | null;
            guaranteedQuotePreserved?: boolean;
            newPilotStartsAllowed?: boolean;
            quoteId?: string | null;
            silentExtensionPerformed?: boolean;
            termsRewritten?: boolean;
        };
        PilotDtosPilotLaunchRequest: {
            /** Format: int64 */
            candidateProductId?: number | null;
            /** Format: date */
            pilotEndDate?: string | null;
            /** Format: date */
            pilotStartDate?: string | null;
            region?: string | null;
            releaseVersion?: string | null;
            requestedAccountIds?: string[] | null;
            segment?: string | null;
            sellingChannel?: string | null;
        };
        PilotDtosPilotLaunchResultDto: {
            /** @enum {string|null} */
            decision?: "INTAKE" | "DECLINE" | "REVISE" | "PILOT" | "SCALE" | null;
            enrolledAccounts?: string[] | null;
            /** Format: date */
            pilotEndDate?: string | null;
            /** Format: date */
            pilotStartDate?: string | null;
            /** Format: int64 */
            proposalId?: number | null;
            rejectedAccounts?: string[] | null;
        };
        PilotDtosProposalDto: {
            baseline?: string | null;
            capabilityKey?: string | null;
            customerProblem?: string | null;
            /** @enum {string|null} */
            decision?: "INTAKE" | "DECLINE" | "REVISE" | "PILOT" | "SCALE" | null;
            /** Format: int64 */
            id?: number | null;
            linkedSku?: string | null;
            ownerId?: string | null;
            proposedCommercialModel?: string | null;
            /** Format: date */
            reviewDate?: string | null;
            sellableSkuCreated?: boolean;
            sourceReferences?: string[] | null;
            stopCondition?: string | null;
            successMetric?: string | null;
            targetSegment?: string | null;
        };
        PilotDtosProposalIntakeRequest: {
            baseline?: string | null;
            capabilityKey?: string | null;
            customerProblem?: string | null;
            linkedSku?: string | null;
            ownerId?: string | null;
            proposedCommercialModel?: string | null;
            /** Format: date */
            reviewDate?: string | null;
            sourceReference?: string | null;
            stopCondition?: string | null;
            successMetric?: string | null;
            targetSegment?: string | null;
        };
        PilotDtosScaleDecisionRequest: {
            independentReviewerId?: string | null;
            proposerId?: string | null;
            rationale?: string | null;
            releasePromotionId?: string | null;
        };
        ProductAttributeDto: {
            /** @enum {string} */
            dataType?: "STRING" | "NUMBER" | "BOOLEAN" | "DATE" | "ENUM" | "MONEY";
            defaultValue?: string;
            displayName?: string;
            enumValues?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            required?: boolean;
            /** Format: int32 */
            sortOrder?: number;
            uuid?: string;
            validationRegex?: string;
        };
        ProductBundleCreateRequest: {
            description?: string | null;
            /** @enum {string|null} */
            discountType?: "PERCENTAGE" | "FIXED_AMOUNT" | "NONE" | null;
            discountValue?: number | null;
            /** Format: int32 */
            maxItems?: number | null;
            /** Format: int32 */
            minItems?: number | null;
            name: string;
            /** Format: int64 */
            productId: number;
        };
        ProductBundleDto: {
            /** Format: date-time */
            createdAt?: string;
            description?: string;
            /** @enum {string} */
            discountType?: "PERCENTAGE" | "FIXED_AMOUNT" | "NONE";
            discountValue?: number;
            /** Format: int64 */
            id?: number;
            items?: components["schemas"]["BundleItemDto"][];
            /** Format: int32 */
            maxItems?: number;
            /** Format: int32 */
            minItems?: number;
            name?: string;
            /** Format: int64 */
            productId?: number;
            status?: string;
            /** Format: date-time */
            updatedAt?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        ProductBundleUpdateRequest: {
            description?: string | null;
            /** @enum {string|null} */
            discountType?: "PERCENTAGE" | "FIXED_AMOUNT" | "NONE" | null;
            discountValue?: number | null;
            /** Format: int32 */
            maxItems?: number | null;
            /** Format: int32 */
            minItems?: number | null;
            name: string;
        };
        ProductCategoryNodeDto: {
            /** Format: int64 */
            categoryNodeId?: number | null;
            /** Format: int64 */
            productId?: number | null;
        };
        ProductCategoryNodeRequest: {
            /** Format: int64 */
            categoryNodeId: number;
        };
        ProductClassificationDto: {
            /** Format: date-time */
            classifiedAt?: string | null;
            countryOfOrigin?: string | null;
            eccn?: string | null;
            hsCode?: string | null;
            /** Format: int64 */
            productId?: number | null;
        };
        ProductCreateRequest: {
            /** @enum {string|null} */
            billingFrequency?: "MONTHLY" | "QUARTERLY" | "ANNUAL" | "ONE_TIME" | null;
            bundle?: boolean;
            /** @enum {string} */
            category: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
            configurable?: boolean;
            currency?: string | null;
            description?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            listPrice?: number | null;
            metadata?: string | null;
            name: string;
            /** @enum {string} */
            productType: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM";
            sku: string;
            unitOfMeasure?: string | null;
        };
        ProductDto: {
            /** @enum {string} */
            billingFrequency?: "MONTHLY" | "QUARTERLY" | "ANNUAL" | "ONE_TIME";
            bundle?: boolean;
            /** @enum {string} */
            category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
            configurable?: boolean;
            /** Format: date-time */
            createdAt?: string;
            createdBy?: string;
            currency?: string;
            description?: string;
            /** Format: date */
            effectiveFrom?: string;
            /** Format: date */
            effectiveTo?: string;
            /** Format: int64 */
            id?: number;
            listPrice?: number;
            metadata?: string;
            name?: string;
            /** @enum {string} */
            productType?: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM";
            sku?: string;
            /** @enum {string} */
            status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
            unitOfMeasure?: string;
            /** Format: date-time */
            updatedAt?: string;
            updatedBy?: string;
            uuid?: string;
            /** Format: int64 */
            version?: number;
        };
        ProductOptionDto: {
            /** @enum {string} */
            adjustmentType?: "ABSOLUTE" | "PERCENTAGE";
            defaultOption?: boolean;
            description?: string;
            /** Format: int64 */
            id?: number;
            name?: string;
            priceAdjustment?: number;
            /** Format: int64 */
            productId?: number;
            /** Format: int32 */
            sortOrder?: number;
            uuid?: string;
        };
        ProductOptionGroupDto: {
            description?: string;
            /** Format: int64 */
            id?: number;
            /** Format: int32 */
            maxSelections?: number;
            /** Format: int32 */
            minSelections?: number;
            name?: string;
            options?: components["schemas"]["ProductOptionDto"][];
            /** Format: int64 */
            productId?: number;
            /** @enum {string} */
            selectionType?: "SINGLE" | "MULTIPLE" | "REQUIRED_SINGLE";
            /** Format: int32 */
            sortOrder?: number;
            uuid?: string;
        };
        ProductRelationshipDtosCreateEligibilityRequest: {
            catalogVersion?: string | null;
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            eligible: boolean;
            /** @enum {string} */
            lifecycleAction: "RENEW" | "AMEND" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CANCEL" | "CONVERT";
            refusalReason?: string | null;
            sku: string;
        };
        ProductRelationshipDtosCreateRelationshipRequest: {
            catalogVersion?: string | null;
            /** Format: date */
            effectiveFrom: string;
            /** Format: date */
            effectiveTo?: string | null;
            quantityMapping?: string | null;
            /** @enum {string} */
            relationshipType: "UPGRADE" | "DOWNGRADE" | "SWAP" | "SUCCESSOR" | "ADD_ON_OF" | "MAINTENANCE_FOR" | "COMPOSITION";
            /** Format: int32 */
            relationshipVersion?: number | null;
            sourceSku: string;
            targetSku: string;
        };
        ProductRelationshipDtosDisputeAuditResponse: {
            actorId?: string | null;
            actorRoles?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** @enum {string|null} */
            eventType?: "DISPUTE_OPENED" | "DISPUTE_RESOLVED" | "RESOLVE_REFUSED" | null;
            fromStatus?: string | null;
            /** Format: int64 */
            id?: number | null;
            reason?: string | null;
            /** Format: int64 */
            relationshipId?: number | null;
            /** Format: int32 */
            relationshipVersion?: number | null;
            toStatus?: string | null;
            uuid?: string | null;
        };
        ProductRelationshipDtosOpenDisputeRequest: {
            reason: string;
        };
        ProductRelationshipDtosProductEligibilityResponse: {
            catalogVersion?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            eligible?: boolean;
            /** Format: int64 */
            id?: number | null;
            /** @enum {string|null} */
            lifecycleAction?: "RENEW" | "AMEND" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CANCEL" | "CONVERT" | null;
            refusalReason?: string | null;
            sku?: string | null;
            uuid?: string | null;
        };
        ProductRelationshipDtosProductRelationshipResponse: {
            catalogVersion?: string | null;
            /** Format: date-time */
            createdAt?: string | null;
            disputeReason?: string | null;
            /** @enum {string|null} */
            disputeStatus?: "ACTIVE" | "CONTESTED" | "RESOLVED" | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            /** Format: int64 */
            id?: number | null;
            /** @enum {string|null} */
            lifecycleStatus?: "DRAFT" | "ACTIVE" | "RETIRED" | null;
            quantityMapping?: string | null;
            /** @enum {string|null} */
            relationshipType?: "UPGRADE" | "DOWNGRADE" | "SWAP" | "SUCCESSOR" | "ADD_ON_OF" | "MAINTENANCE_FOR" | "COMPOSITION" | null;
            /** Format: int32 */
            relationshipVersion?: number | null;
            resolutionNote?: string | null;
            sourceSku?: string | null;
            targetSku?: string | null;
            /** Format: date-time */
            updatedAt?: string | null;
            uuid?: string | null;
        };
        ProductRelationshipDtosResolveDisputeRequest: {
            resolutionNote: string;
        };
        ProductUpdateRequest: {
            /** @enum {string|null} */
            billingFrequency?: "MONTHLY" | "QUARTERLY" | "ANNUAL" | "ONE_TIME" | null;
            bundle?: boolean | null;
            /** @enum {string|null} */
            category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON" | null;
            configurable?: boolean | null;
            currency?: string | null;
            description?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            listPrice?: number | null;
            metadata?: string | null;
            name?: string | null;
            /** @enum {string|null} */
            productType?: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM" | null;
            /** @enum {string|null} */
            status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED" | null;
            unitOfMeasure?: string | null;
        };
        PublishedProductDto: {
            /** @enum {string} */
            billingFrequency?: "MONTHLY" | "QUARTERLY" | "ANNUAL" | "ONE_TIME";
            bundle?: boolean;
            catalogVersionId?: string;
            /** @enum {string} */
            category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
            configurable?: boolean;
            currency?: string;
            description?: string;
            /** Format: date */
            effectiveFrom?: string;
            /** Format: date */
            effectiveTo?: string;
            listPrice?: number;
            name?: string;
            /** Format: int64 */
            productId?: number;
            /** @enum {string} */
            productType?: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM";
            productUuid?: string;
            sku?: string;
            /** @enum {string} */
            status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
            unitOfMeasure?: string;
        };
        ResolvedBundleDto: {
            /** Format: int64 */
            bundleId?: number;
            components?: components["schemas"]["ResolvedBundleDtoComponent"][];
            /** Format: int32 */
            level?: number;
            /** Format: int32 */
            maxItems?: number;
            /** Format: int32 */
            minItems?: number;
            name?: string;
            /** Format: int64 */
            productId?: number;
            sku?: string;
        };
        ResolvedBundleDtoComponent: {
            bundle?: components["schemas"]["ResolvedBundleDto"];
            catalogVersionId?: string;
            /** Format: int32 */
            catalogVersionNumber?: number;
            /** Format: int32 */
            maxQuantity?: number;
            /** Format: int32 */
            minQuantity?: number;
            name?: string;
            /** Format: int64 */
            productId?: number;
            /** Format: int32 */
            quantity?: number;
            required?: boolean;
            sku?: string;
            /** Format: int32 */
            sortOrder?: number;
        };
        ScopedEligibilityDtosCandidateEligibilityResult: {
            eligibilityRevision?: string | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            /** Format: int32 */
            matchedPolicyVersion?: number | null;
            /** Format: int64 */
            matchedRuleId?: number | null;
            /** Format: int64 */
            productId?: number | null;
            reasonCode?: string | null;
            /** @enum {string|null} */
            verdict?: "ELIGIBLE" | "INELIGIBLE" | "UNDETERMINED" | null;
        };
        ScopedEligibilityDtosCreateRuleRequest: {
            accountId?: string | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            intent?: string | null;
            /** Format: int32 */
            policyVersion?: number | null;
            /** Format: int64 */
            productId?: number | null;
            reasonCode?: string | null;
            region?: string | null;
            releaseVersion?: string | null;
            segment?: string | null;
            sellingChannel?: string | null;
            /** @enum {string|null} */
            verdict?: "ELIGIBLE" | "INELIGIBLE" | "UNDETERMINED" | null;
        };
        ScopedEligibilityDtosEvaluateEligibilityRequest: {
            accountId?: string | null;
            /** Format: date */
            asOf?: string | null;
            intent?: string | null;
            productIds?: number[] | null;
            region?: string | null;
            releaseVersion?: string | null;
            segment?: string | null;
            sellingChannel?: string | null;
            tenantId?: string | null;
        };
        ScopedEligibilityDtosEvaluateEligibilityResponse: {
            /** Format: date */
            asOf?: string | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            results?: components["schemas"]["ScopedEligibilityDtosCandidateEligibilityResult"][] | null;
            tenantId?: string | null;
        };
        ScopedEligibilityDtosPriorEligibilityAssertion: {
            eligibilityRevision?: string | null;
            /** Format: int64 */
            productId?: number | null;
        };
        ScopedEligibilityDtosReEvaluateEligibilityRequest: {
            accountId?: string | null;
            /** Format: date */
            asOf?: string | null;
            intent?: string | null;
            priorAssertions?: components["schemas"]["ScopedEligibilityDtosPriorEligibilityAssertion"][] | null;
            region?: string | null;
            releaseVersion?: string | null;
            segment?: string | null;
            sellingChannel?: string | null;
            tenantId?: string | null;
        };
        ScopedEligibilityDtosReEvaluateEligibilityResponse: {
            /** Format: date */
            asOf?: string | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            results?: components["schemas"]["ScopedEligibilityDtosReEvaluatedCandidateResult"][] | null;
            tenantId?: string | null;
        };
        ScopedEligibilityDtosReEvaluatedCandidateResult: {
            assignmentChanged?: boolean;
            currentEligibilityRevision?: string | null;
            /** Format: date-time */
            evaluatedAt?: string | null;
            /** Format: int32 */
            matchedPolicyVersion?: number | null;
            /** Format: int64 */
            matchedRuleId?: number | null;
            priorEligibilityRevision?: string | null;
            /** Format: int64 */
            productId?: number | null;
            reasonCode?: string | null;
            /** @enum {string|null} */
            verdict?: "ELIGIBLE" | "INELIGIBLE" | "UNDETERMINED" | null;
        };
        ScopedEligibilityDtosRuleResponse: {
            accountId?: string | null;
            active?: boolean;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            /** Format: int64 */
            id?: number | null;
            intent?: string | null;
            /** Format: int32 */
            policyVersion?: number;
            /** Format: int64 */
            productId?: number | null;
            reasonCode?: string | null;
            region?: string | null;
            releaseVersion?: string | null;
            segment?: string | null;
            sellingChannel?: string | null;
            tenantId?: string | null;
            uuid?: string | null;
            /** @enum {string|null} */
            verdict?: "ELIGIBLE" | "INELIGIBLE" | "UNDETERMINED" | null;
        };
        ScopedEligibilityDtosUpdateRuleRequest: {
            active?: boolean | null;
            /** Format: date */
            effectiveFrom?: string | null;
            /** Format: date */
            effectiveTo?: string | null;
            reasonCode?: string | null;
            /** @enum {string|null} */
            verdict?: "ELIGIBLE" | "INELIGIBLE" | "UNDETERMINED" | null;
        };
        SellPermissionDtosAdminSellPermissionPreviewDto: {
            coTermsAllowed?: boolean;
            /** Format: date */
            coTermsCutoffDate?: string | null;
            expansionAllowed?: boolean;
            /** Format: date */
            expansionCutoffDate?: string | null;
            /** @enum {string|null} */
            lifecycleStatus?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED" | null;
            newSalesAllowed?: boolean;
            /** Format: date */
            newSalesCutoffDate?: string | null;
            /** Format: date */
            newSalesEffectiveFrom?: string | null;
            newSalesExceptionIntent?: string | null;
            /** Format: int64 */
            productId?: number | null;
            renewalsAllowed?: boolean;
            /** Format: date */
            renewalsCutoffDate?: string | null;
            requireIncumbentEntitlement?: boolean;
            retirementRecord?: components["schemas"]["SellPermissionDtosRetirementRecordDto"] | null;
            sku?: string | null;
            /** Format: int64 */
            successorProductId?: number | null;
            successorSku?: string | null;
            supportAllowed?: boolean;
            /** Format: date */
            supportCutoffDate?: string | null;
        };
        SellPermissionDtosRetireProductCommand: {
            actorId?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            reason?: string | null;
        };
        SellPermissionDtosRetirementRecordDto: {
            actorId?: string | null;
            /** Format: date */
            effectiveDate?: string | null;
            /** Format: int64 */
            productId?: number | null;
            reason?: string | null;
            /** Format: date-time */
            recordedAt?: string | null;
            sku?: string | null;
        };
        SellPermissionDtosUpsertSellPermissionRequest: {
            coTermsAllowed?: boolean;
            /** Format: date */
            coTermsCutoffDate?: string | null;
            expansionAllowed?: boolean;
            /** Format: date */
            expansionCutoffDate?: string | null;
            newSalesAllowed?: boolean;
            /** Format: date */
            newSalesCutoffDate?: string | null;
            /** Format: date */
            newSalesEffectiveFrom?: string | null;
            newSalesExceptionIntent?: string | null;
            renewalsAllowed?: boolean;
            /** Format: date */
            renewalsCutoffDate?: string | null;
            requireIncumbentEntitlement?: boolean;
            /** Format: int64 */
            successorProductId?: number | null;
            supportAllowed?: boolean;
            /** Format: date */
            supportCutoffDate?: string | null;
        };
        SellerReadDtosSellerCatalogPageDto: {
            content?: components["schemas"]["ProductDto"][] | null;
            facets?: components["schemas"]["SellerReadDtosSellerFacetCounts"] | null;
            hasNext?: boolean;
            /** Format: int32 */
            page?: number;
            /** Format: int32 */
            size?: number;
            /** Format: int64 */
            totalElements?: number;
            /** Format: int32 */
            totalPages?: number;
        };
        SellerReadDtosSellerFacetCounts: {
            byCategory?: {
                [key: string]: number;
            } | null;
            byStatus?: {
                [key: string]: number;
            } | null;
        };
        Sort: {
            empty?: boolean;
            sorted?: boolean;
            unsorted?: boolean;
        };
        SupplierFeedDtosExistingCatalogState: {
            ambiguousSkus?: string[] | null;
            existingBySku?: {
                [key: string]: components["schemas"]["SupplierFeedDtosExistingProductRecord"];
            } | null;
            fieldOwnership?: {
                [key: string]: "SUPPLIER_OWNED" | "LOCALLY_OWNED";
            } | null;
            validComponentSkus?: string[] | null;
        };
        SupplierFeedDtosExistingProductRecord: {
            active?: boolean;
            currentRevision?: string | null;
            localDescription?: string | null;
            sku?: string | null;
        };
        SupplierFeedDtosFeedApplyResultDto: {
            /** Format: int32 */
            appliedChangeCount?: number;
            /** Format: int64 */
            batchId?: number | null;
            draftId?: string | null;
            idempotencyKey?: string | null;
            idempotentReplay?: boolean;
            /** Format: int32 */
            liveCatalogWrites?: number;
            ownershipConflicts?: components["schemas"]["SupplierFeedDtosFieldOwnershipConflict"][] | null;
            preservedOmittedActiveSkus?: string[] | null;
        };
        SupplierFeedDtosFeedPreviewResultDto: {
            /** Format: int32 */
            autoMergedCount?: number;
            /** Format: int32 */
            errorCount?: number;
            errors?: components["schemas"]["SupplierFeedDtosRowValidationError"][] | null;
            externalId?: string | null;
            /** Format: int32 */
            insertCount?: number;
            /** Format: int32 */
            liveCatalogWrites?: number;
            ownershipConflicts?: components["schemas"]["SupplierFeedDtosFieldOwnershipConflict"][] | null;
            preservedOmittedActiveSkus?: string[] | null;
            /** Format: int32 */
            retireCount?: number;
            /** Format: int32 */
            reviseCount?: number;
            revision?: string | null;
            source?: string | null;
            /** Format: int32 */
            totalRows?: number;
            /** Format: int32 */
            validRows?: number;
        };
        SupplierFeedDtosFieldOwnershipConflict: {
            fieldName?: string | null;
            preservedLocalValue?: string | null;
            /** Format: int32 */
            rowNumber?: number;
            sku?: string | null;
            supplierProposedValue?: string | null;
        };
        SupplierFeedDtosRowValidationError: {
            detail?: string | null;
            errorCode?: string | null;
            fieldName?: string | null;
            /** Format: int32 */
            rowNumber?: number;
            sku?: string | null;
        };
        SupplierFeedDtosStageAndEvaluatePayload: {
            catalogState?: components["schemas"]["SupplierFeedDtosExistingCatalogState"] | null;
            feed?: components["schemas"]["SupplierFeedDtosSupplierFeedRequest"] | null;
        };
        SupplierFeedDtosSupplierFeedRequest: {
            externalId?: string | null;
            idempotencyKey?: string | null;
            revision?: string | null;
            rows?: components["schemas"]["SupplierFeedDtosSupplierFeedRow"][] | null;
            source?: string | null;
            tenantId?: string | null;
        };
        SupplierFeedDtosSupplierFeedRow: {
            attributes?: {
                [key: string]: string;
            } | null;
            baseRevision?: string | null;
            componentSku?: string | null;
            description?: string | null;
            /** @enum {string|null} */
            operation?: "INSERT" | "REVISE" | "RETIRE" | null;
            /** Format: int32 */
            rowNumber?: number;
            sku?: string | null;
            unit?: string | null;
        };
        TagVersionRequest: {
            tag: string;
        };
        VersionedSchemaDtosAttributeConstraintDef: {
            allowedEnumCodes?: string[] | null;
            allowedUnits?: string[] | null;
            attributeKey?: string | null;
            /** @enum {string|null} */
            dataType?: "STRING" | "NUMBER" | "BOOLEAN" | "DATE" | "ENUM" | "MONEY" | null;
            defaultValue?: string | null;
            required?: boolean;
        };
        VersionedSchemaDtosCategoryConstraintLayer: {
            attributes?: components["schemas"]["VersionedSchemaDtosAttributeConstraintDef"][] | null;
            /** Format: int64 */
            categoryId?: number | null;
            categoryName?: string | null;
            /** Format: int32 */
            depth?: number;
        };
        VersionedSchemaDtosPinSchemaReleaseRequest: {
            /** Format: int64 */
            categoryNodeId?: number | null;
            compatiblePricingCoverage?: boolean;
            layers?: components["schemas"]["VersionedSchemaDtosCategoryConstraintLayer"][] | null;
            priorReleaseId?: string | null;
            referencedSkus?: components["schemas"]["VersionedSchemaDtosSkuAttributeUsage"][] | null;
            releaseId?: string | null;
            retainedOnPriorReleaseSkus?: string[] | null;
        };
        VersionedSchemaDtosResolvedAttributeField: {
            allowedEnumCodes?: string[] | null;
            allowedUnits?: string[] | null;
            attributeKey?: string | null;
            /** @enum {string|null} */
            dataType?: "STRING" | "NUMBER" | "BOOLEAN" | "DATE" | "ENUM" | "MONEY" | null;
            defaultValue?: string | null;
            /** Format: int64 */
            inheritedFromCategoryId?: number | null;
            /** Format: int64 */
            narrowedByCategoryId?: number | null;
            required?: boolean;
            /** Format: int32 */
            sourceLevel?: number;
        };
        VersionedSchemaDtosResolvedAttributeSchemaDto: {
            /** Format: int64 */
            categoryNodeId?: number | null;
            fields?: components["schemas"]["VersionedSchemaDtosResolvedAttributeField"][] | null;
            releaseId?: string | null;
            schemaDigest?: string | null;
            /** Format: int32 */
            schemaVersion?: number;
        };
        VersionedSchemaDtosSkuAttributeUsage: {
            attributeKey?: string | null;
            billingUnit?: string | null;
            enumCode?: string | null;
            pinnedReleaseId?: string | null;
            /** Format: int64 */
            productId?: number | null;
            sku?: string | null;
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
    ProductAdoptionController_measureAdoptionFunnel: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AdoptionDtosAdoptionFunnelRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAdoptionDtosAdoptionFunnelResultDto"];
                };
            };
        };
    };
    ProductAdoptionController_proposeRetirementReview: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AdoptionDtosRetirementProposalRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAdoptionDtosRetirementProposalResultDto"];
                };
            };
        };
    };
    AttributeSchemaReleaseController_pinRelease: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["VersionedSchemaDtosPinSchemaReleaseRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseVersionedSchemaDtosResolvedAttributeSchemaDto"];
                };
            };
        };
    };
    AttributeSchemaReleaseController_getPinnedRelease: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                releaseId: string;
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
                    "application/json": components["schemas"]["ApiResponseVersionedSchemaDtosResolvedAttributeSchemaDto"];
                };
            };
        };
    };
    CategoryTreeController_tree: {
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
                    "application/json": components["schemas"]["ApiResponseListCategoryNodeDto"];
                };
            };
        };
    };
    CategoryTreeController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["CategoryNodeCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseCategoryNodeDto"];
                };
            };
        };
    };
    CategoryTreeController_schema: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                nodeId: number;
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
                    "application/json": components["schemas"]["ApiResponseAttributeSchemaDto"];
                };
            };
        };
    };
    CategoryTreeController_assignAttribute: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                nodeId: number;
                attributeId: number;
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
                    "application/json": components["schemas"]["ApiResponseAttributeSchemaDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_createFamily: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosCreateFamilyRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosProductFamilyDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_migrateLegacySingleSku: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosLegacyProductMigrationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosLegacyMigrationResultDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_createChannelOffer: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosCreateChannelOfferRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosChannelOfferDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_searchOffers: {
        parameters: {
            query: {
                channel: string;
                market: string;
                accountId?: string;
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
                    "application/json": components["schemas"]["ApiResponseListFamilyOfferDtosChannelOfferDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_selectOffer: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosOfferSelectionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosOfferSelectionResultDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_withdrawOffer: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                offerId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosWithdrawOfferRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosChannelOfferDto"];
                };
            };
        };
    };
    FamilyVariantOfferController_createVariant: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FamilyOfferDtosCreateVariantRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFamilyOfferDtosSellableVariantDto"];
                };
            };
        };
    };
    ProductChangeImpactController_evaluateAdoptionFunnel: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ChangeImpactDtosFunnelEvaluationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseChangeImpactDtosFunnelAdoptionResultDto"];
                };
            };
        };
    };
    ProductChangeImpactController_evaluateLaunchReadiness: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ChangeImpactDtosLaunchReadinessRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseChangeImpactDtosLaunchReadinessResultDto"];
                };
            };
        };
    };
    ProductChangeImpactController_previewChangeImpact: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ChangeImpactDtosChangeImpactPreviewRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseChangeImpactDtosChangeImpactPreviewDto"];
                };
            };
        };
    };
    LaunchReadinessController_handleDigestDrift: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LaunchReadinessDtosDriftInvalidationRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLaunchReadinessDtosDriftInvalidationResultDto"];
                };
            };
        };
    };
    LaunchReadinessController_evaluateScope: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LaunchReadinessDtosScopeReadinessRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLaunchReadinessDtosScopeReadinessEvaluationDto"];
                };
            };
        };
    };
    LaunchReadinessController_promoteRelease: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LaunchReadinessDtosPromoteScopesRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLaunchReadinessDtosPromotionResultDto"];
                };
            };
        };
    };
    LaunchReadinessController_listVerdictHistory: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                releaseId: string;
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
                    "application/json": components["schemas"]["ApiResponseListLaunchReadinessDtosVerdictAuditDto"];
                };
            };
        };
    };
    LaunchReadinessController_verifyVerdictBinding: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["LaunchReadinessDtosVerifyVerdictBindingRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseLaunchReadinessDtosVerdictBindingCheckDto"];
                };
            };
        };
    };
    ProductPilotController_submitIntake: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PilotDtosProposalIntakeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePilotDtosProposalDto"];
                };
            };
        };
    };
    ProductPilotController_evaluateGuaranteedQuote: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                proposalId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PilotDtosGuaranteedQuoteCheckRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePilotDtosGuaranteedQuoteCheckResult"];
                };
            };
        };
    };
    ProductPilotController_launchPilot: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                proposalId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PilotDtosPilotLaunchRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePilotDtosPilotLaunchResultDto"];
                };
            };
        };
    };
    ProductPilotController_approveScale: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                proposalId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["PilotDtosScaleDecisionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponsePilotDtosProposalDto"];
                };
            };
        };
    };
    CatalogController_publish: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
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
                    "application/json": components["schemas"]["ApiResponseCatalogVersionDto"];
                };
            };
        };
    };
    SellerCatalogController_searchSellerCatalog: {
        parameters: {
            query?: {
                accountId?: string;
                segment?: string;
                region?: string;
                sellingChannel?: string;
                intent?: string;
                releaseVersion?: string;
                asOf?: string;
                category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
                status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
                q?: string;
                page?: number;
                size?: number;
                catalogVersion?: string;
                assignmentDigest?: string;
            };
            header?: {
                "If-None-Match"?: string;
            };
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
                    "application/json": components["schemas"]["ApiResponseSellerReadDtosSellerCatalogPageDto"];
                };
            };
        };
    };
    SellerCatalogController_getProductLean: {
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    SupplierFeedController_applyToDraft: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SupplierFeedDtosStageAndEvaluatePayload"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSupplierFeedDtosFeedApplyResultDto"];
                };
            };
        };
    };
    SupplierFeedController_previewFeed: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["SupplierFeedDtosStageAndEvaluatePayload"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSupplierFeedDtosFeedPreviewResultDto"];
                };
            };
        };
    };
    CatalogController_latest: {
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
                    "application/json": components["schemas"]["ApiResponseCatalogVersionDto"];
                };
            };
        };
    };
    CatalogController_latestProducts: {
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
                    "application/json": components["schemas"]["ApiResponseListPublishedProductDto"];
                };
            };
        };
    };
    CatalogController_getVersion: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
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
                    "application/json": components["schemas"]["ApiResponseCatalogVersionDto"];
                };
            };
        };
    };
    CatalogController_resolvePin: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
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
                    "application/json": components["schemas"]["ApiResponseCatalogPinDto"];
                };
            };
        };
    };
    CatalogController_products: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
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
                    "application/json": components["schemas"]["ApiResponseListPublishedProductDto"];
                };
            };
        };
    };
    CatalogController_product: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponsePublishedProductDto"];
                };
            };
        };
    };
    ConfigurationRuleController_list: {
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
                    "application/json": components["schemas"]["ApiResponsePageConfigurationRuleDto"];
                };
            };
        };
    };
    ConfigurationRuleController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ConfigRuleCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConfigurationRuleDto"];
                };
            };
        };
    };
    ConfigurationRuleController_getByProduct: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseListConfigurationRuleDto"];
                };
            };
        };
    };
    ConfigurationRuleController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseConfigurationRuleDto"];
                };
            };
        };
    };
    ConfigurationRuleController_update: {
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
                "application/json": components["schemas"]["ConfigRuleUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseConfigurationRuleDto"];
                };
            };
        };
    };
    ConfigurationRuleController_delete: {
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
    ConfigurationRuleController_validate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": number[];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseListString"];
                };
            };
        };
    };
    ModelVersionController_active: {
        parameters: {
            query: {
                artefactType: "CATALOG" | "RULE_SET" | "PRICING_PROCEDURE" | "POLICY";
                artefactKey: string;
                environment?: string;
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
                    "application/json": components["schemas"]["ApiResponseActiveVersionDto"];
                };
            };
        };
    };
    ModelVersionController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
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
                    "application/json": components["schemas"]["ApiResponseModelVersionDto"];
                };
            };
        };
    };
    ModelVersionController_activate: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ActivateVersionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseActiveVersionDto"];
                };
            };
        };
    };
    ModelVersionController_tag: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                versionId: string;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["TagVersionRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseModelVersionDto"];
                };
            };
        };
    };
    ProductAttributeController_listAttributes: {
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
                    "application/json": components["schemas"]["ApiResponsePageProductAttributeDto"];
                };
            };
        };
    };
    ProductAttributeController_createAttribute: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AttributeCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductAttributeDto"];
                };
            };
        };
    };
    ProductAttributeController_getAttributeValues: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseListAttributeValueDto"];
                };
            };
        };
    };
    ProductAttributeController_setAttributeValue: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["AttributeValueSetRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseAttributeValueDto"];
                };
            };
        };
    };
    ProductAttributeController_getAttribute: {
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
                    "application/json": components["schemas"]["ApiResponseProductAttributeDto"];
                };
            };
        };
    };
    ProductAttributeController_deleteAttribute: {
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
    ProductBundleController_list: {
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
                    "application/json": components["schemas"]["ApiResponsePageProductBundleDto"];
                };
            };
        };
    };
    ProductBundleController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProductBundleCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductBundleDto"];
                };
            };
        };
    };
    ProductBundleController_getByProductId: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseListProductBundleDto"];
                };
            };
        };
    };
    FrozenBundleSnapshotController_freezeSnapshot: {
        parameters: {
            query?: {
                writePath?: "CREATE" | "ADD_ITEM" | "IMPORT" | "COMPOSE";
            };
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["FrozenBundleDtosFreezeBundleSnapshotRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseFrozenBundleDtosFrozenBundleSnapshotDto"];
                };
            };
        };
    };
    FrozenBundleSnapshotController_resolveFrozenRelease: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                releaseVersion: string;
                rootProductId: number;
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
                    "application/json": components["schemas"]["ApiResponseFrozenBundleDtosFrozenBundleSnapshotDto"];
                };
            };
        };
    };
    ProductBundleController_updateItem: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                bundleId: number;
                itemId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["BundleItemUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductBundleDto"];
                };
            };
        };
    };
    ProductBundleController_removeItem: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                bundleId: number;
                itemId: number;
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
    ProductBundleController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseProductBundleDto"];
                };
            };
        };
    };
    ProductBundleController_update: {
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
                "application/json": components["schemas"]["ProductBundleUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductBundleDto"];
                };
            };
        };
    };
    ProductBundleController_delete: {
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
    ProductBundleController_addItem: {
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
                "application/json": components["schemas"]["BundleItemCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductBundleDto"];
                };
            };
        };
    };
    BundleStructureController_resolve: {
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
                    "application/json": components["schemas"]["ApiResponseResolvedBundleDto"];
                };
            };
        };
    };
    BundleStructureController_compose: {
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
                "application/json": components["schemas"]["ComposeBundleRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseResolvedBundleDto"];
                };
            };
        };
    };
    ProductRelationshipController_listEligibility: {
        parameters: {
            query?: {
                sku?: string;
                lifecycleAction?: "RENEW" | "AMEND" | "UPGRADE" | "DOWNGRADE" | "SWAP" | "CANCEL" | "CONVERT";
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
                    "application/json": components["schemas"]["ApiResponseListProductRelationshipDtosProductEligibilityResponse"];
                };
            };
        };
    };
    ProductRelationshipController_createEligibility: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProductRelationshipDtosCreateEligibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductEligibilityResponse"];
                };
            };
        };
    };
    ProductOptionController_createGroup: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OptionGroupCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductOptionGroupDto"];
                };
            };
        };
    };
    ProductOptionController_getGroupsByProduct: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseListProductOptionGroupDto"];
                };
            };
        };
    };
    ProductOptionController_addOption: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                groupId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["OptionCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductOptionGroupDto"];
                };
            };
        };
    };
    ProductOptionController_getGroup: {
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
                    "application/json": components["schemas"]["ApiResponseProductOptionGroupDto"];
                };
            };
        };
    };
    ProductOptionController_deleteGroup: {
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
    ProductRelationshipController_listRelationships: {
        parameters: {
            query?: {
                sourceSku?: string;
                relationshipType?: "UPGRADE" | "DOWNGRADE" | "SWAP" | "SUCCESSOR" | "ADD_ON_OF" | "MAINTENANCE_FOR" | "COMPOSITION";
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
                    "application/json": components["schemas"]["ApiResponseListProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductRelationshipController_createRelationship: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProductRelationshipDtosCreateRelationshipRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductRelationshipController_activateRelationship: {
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
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductRelationshipController_getDisputeAudit: {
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
                    "application/json": components["schemas"]["ApiResponseListProductRelationshipDtosDisputeAuditResponse"];
                };
            };
        };
    };
    ProductRelationshipController_openDispute: {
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
                "application/json": components["schemas"]["ProductRelationshipDtosOpenDisputeRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductRelationshipController_resolveDispute: {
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
                "application/json": components["schemas"]["ProductRelationshipDtosResolveDisputeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductRelationshipController_retireRelationship: {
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
                    "application/json": components["schemas"]["ApiResponseProductRelationshipDtosProductRelationshipResponse"];
                };
            };
        };
    };
    ProductController_list: {
        parameters: {
            query?: {
                page?: number;
                size?: number;
                sort?: string;
                productType?: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM";
                category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
                status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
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
                    "application/json": components["schemas"]["ApiResponsePageProductDto"];
                };
            };
        };
    };
    ProductController_create: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProductCreateRequest"];
            };
        };
        responses: {
            /** @description Success */
            201: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ScopedEligibilityController_evaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ScopedEligibilityDtosEvaluateEligibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseScopedEligibilityDtosEvaluateEligibilityResponse"];
                };
            };
        };
    };
    ScopedEligibilityController_reEvaluate: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ScopedEligibilityDtosReEvaluateEligibilityRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseScopedEligibilityDtosReEvaluateEligibilityResponse"];
                };
            };
        };
    };
    ScopedEligibilityController_listRules: {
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
                    "application/json": components["schemas"]["ApiResponseListScopedEligibilityDtosRuleResponse"];
                };
            };
        };
    };
    ScopedEligibilityController_createRule: {
        parameters: {
            query?: never;
            header?: never;
            path?: never;
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ScopedEligibilityDtosCreateRuleRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseScopedEligibilityDtosRuleResponse"];
                };
            };
        };
    };
    ScopedEligibilityController_updateRule: {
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
                "application/json": components["schemas"]["ScopedEligibilityDtosUpdateRuleRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseScopedEligibilityDtosRuleResponse"];
                };
            };
        };
    };
    ScopedEligibilityController_deleteRule: {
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
    ProductController_search: {
        parameters: {
            query: {
                q: string;
                page?: number;
                size?: number;
                sort?: string;
                productType?: "SAAS_SEAT_NAMED" | "SAAS_SEAT_CONCURRENT" | "SAAS_USAGE_METERED" | "SAAS_FLAT_RATE" | "ONPREM_PERPETUAL" | "ONPREM_CORE" | "ONPREM_SUBSCRIPTION" | "ONPREM_SUPPORT" | "HYBRID_PORTABLE" | "HYBRID_MIGRATION_RAMP" | "SUPPORT_BASIC" | "SUPPORT_PREMIUM" | "SUPPORT_ENTERPRISE" | "PROFESSIONAL_SERVICES" | "TRAINING" | "ADD_ON_API" | "ADD_ON_STORAGE" | "ADD_ON_ANALYTICS" | "ADD_ON_SECURITY" | "ADD_ON_INTEGRATION" | "HARDWARE" | "CUSTOM";
                category?: "SUBSCRIPTION" | "LICENSE" | "SUPPORT" | "SERVICES" | "ADD_ON";
                status?: "DRAFT" | "ACTIVE" | "DEPRECATED" | "RETIRED";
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
                    "application/json": components["schemas"]["ApiResponsePageProductDto"];
                };
            };
        };
    };
    ProductController_getBySku: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                sku: string;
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ProductController_getById: {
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ProductController_update: {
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
                "application/json": components["schemas"]["ProductUpdateRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ProductController_delete: {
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
    ProductController_activate: {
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ProductController_deprecate: {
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    ProductController_retire: {
        parameters: {
            query: {
                reason: string;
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
                    "application/json": components["schemas"]["ApiResponseProductDto"];
                };
            };
        };
    };
    SellPermissionController_retireWithRecord: {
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
                "application/json": components["schemas"]["SellPermissionDtosRetireProductCommand"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSellPermissionDtosRetirementRecordDto"];
                };
            };
        };
    };
    SellPermissionController_getRetirementRecord: {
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
                    "application/json": components["schemas"]["ApiResponseSellPermissionDtosRetirementRecordDto"];
                };
            };
        };
    };
    SellPermissionController_adminPreview: {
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
                    "application/json": components["schemas"]["ApiResponseSellPermissionDtosAdminSellPermissionPreviewDto"];
                };
            };
        };
    };
    SellPermissionController_upsertPermission: {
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
                "application/json": components["schemas"]["SellPermissionDtosUpsertSellPermissionRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseSellPermissionDtosAdminSellPermissionPreviewDto"];
                };
            };
        };
    };
    ProductCategoryNodeController_schema: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseAttributeSchemaDto"];
                };
            };
        };
    };
    ProductCategoryNodeController_place: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ProductCategoryNodeRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductCategoryNodeDto"];
                };
            };
        };
    };
    ProductClassificationController_get: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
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
                    "application/json": components["schemas"]["ApiResponseProductClassificationDto"];
                };
            };
        };
    };
    ProductClassificationController_classify: {
        parameters: {
            query?: never;
            header?: never;
            path: {
                productId: number;
            };
            cookie?: never;
        };
        requestBody: {
            content: {
                "application/json": components["schemas"]["ClassifyProductRequest"];
            };
        };
        responses: {
            /** @description Success */
            200: {
                headers: {
                    [name: string]: unknown;
                };
                content: {
                    "application/json": components["schemas"]["ApiResponseProductClassificationDto"];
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
export const pathsApiV1CatalogSellerProductsGetParametersQueryCategoryValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/catalog/seller/products"]["get"]["parameters"]["query"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const pathsApiV1CatalogSellerProductsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/catalog/seller/products"]["get"]["parameters"]["query"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const pathsApiV1ModelVersionsActiveGetParametersQueryArtefactTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/model-versions/active"]["get"]["parameters"]["query"]["artefactType"]> = ["CATALOG", "RULE_SET", "PRICING_PROCEDURE", "POLICY"];
export const pathsApiV1ProductBundlesSnapshotsFreezePostParametersQueryWritePathValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/product-bundles/snapshots/freeze"]["post"]["parameters"]["query"]["writePath"]> = ["CREATE", "ADD_ITEM", "IMPORT", "COMPOSE"];
export const pathsApiV1ProductEligibilityGetParametersQueryLifecycleActionValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/product-eligibility"]["get"]["parameters"]["query"]["lifecycleAction"]> = ["RENEW", "AMEND", "UPGRADE", "DOWNGRADE", "SWAP", "CANCEL", "CONVERT"];
export const pathsApiV1ProductRelationshipsGetParametersQueryRelationshipTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/product-relationships"]["get"]["parameters"]["query"]["relationshipType"]> = ["UPGRADE", "DOWNGRADE", "SWAP", "SUCCESSOR", "ADD_ON_OF", "MAINTENANCE_FOR", "COMPOSITION"];
export const pathsApiV1ProductsGetParametersQueryProductTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products"]["get"]["parameters"]["query"]["productType"]> = ["SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "SAAS_USAGE_METERED", "SAAS_FLAT_RATE", "ONPREM_PERPETUAL", "ONPREM_CORE", "ONPREM_SUBSCRIPTION", "ONPREM_SUPPORT", "HYBRID_PORTABLE", "HYBRID_MIGRATION_RAMP", "SUPPORT_BASIC", "SUPPORT_PREMIUM", "SUPPORT_ENTERPRISE", "PROFESSIONAL_SERVICES", "TRAINING", "ADD_ON_API", "ADD_ON_STORAGE", "ADD_ON_ANALYTICS", "ADD_ON_SECURITY", "ADD_ON_INTEGRATION", "HARDWARE", "CUSTOM"];
export const pathsApiV1ProductsGetParametersQueryCategoryValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products"]["get"]["parameters"]["query"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const pathsApiV1ProductsGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products"]["get"]["parameters"]["query"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const pathsApiV1ProductsSearchGetParametersQueryProductTypeValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products/search"]["get"]["parameters"]["query"]["productType"]> = ["SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "SAAS_USAGE_METERED", "SAAS_FLAT_RATE", "ONPREM_PERPETUAL", "ONPREM_CORE", "ONPREM_SUBSCRIPTION", "ONPREM_SUPPORT", "HYBRID_PORTABLE", "HYBRID_MIGRATION_RAMP", "SUPPORT_BASIC", "SUPPORT_PREMIUM", "SUPPORT_ENTERPRISE", "PROFESSIONAL_SERVICES", "TRAINING", "ADD_ON_API", "ADD_ON_STORAGE", "ADD_ON_ANALYTICS", "ADD_ON_SECURITY", "ADD_ON_INTEGRATION", "HARDWARE", "CUSTOM"];
export const pathsApiV1ProductsSearchGetParametersQueryCategoryValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products/search"]["get"]["parameters"]["query"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const pathsApiV1ProductsSearchGetParametersQueryStatusValues: ReadonlyArray<FlattenedDeepRequired<paths>["/api/v1/products/search"]["get"]["parameters"]["query"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const attributeCreateRequestDataTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["AttributeCreateRequest"]["dataType"]> = ["STRING", "NUMBER", "BOOLEAN", "DATE", "ENUM", "MONEY"];
export const configRuleCreateRequestRuleTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConfigRuleCreateRequest"]["ruleType"]> = ["REQUIRES", "EXCLUDES", "RECOMMENDS", "DEFAULT", "VALIDATES"];
export const configRuleUpdateRequestRuleTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConfigRuleUpdateRequest"]["ruleType"]> = ["REQUIRES", "EXCLUDES", "RECOMMENDS", "DEFAULT", "VALIDATES"];
export const configRuleUpdateRequestStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConfigRuleUpdateRequest"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const configurationRuleDtoRuleTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ConfigurationRuleDto"]["ruleType"]> = ["REQUIRES", "EXCLUDES", "RECOMMENDS", "DEFAULT", "VALIDATES"];
export const optionGroupCreateRequestSelectionTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["OptionGroupCreateRequest"]["selectionType"]> = ["SINGLE", "MULTIPLE", "REQUIRED_SINGLE"];
export const productAttributeDtoDataTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductAttributeDto"]["dataType"]> = ["STRING", "NUMBER", "BOOLEAN", "DATE", "ENUM", "MONEY"];
export const productBundleDtoDiscountTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductBundleDto"]["discountType"]> = ["PERCENTAGE", "FIXED_AMOUNT", "NONE"];
export const productCreateRequestCategoryValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductCreateRequest"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const productCreateRequestProductTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductCreateRequest"]["productType"]> = ["SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "SAAS_USAGE_METERED", "SAAS_FLAT_RATE", "ONPREM_PERPETUAL", "ONPREM_CORE", "ONPREM_SUBSCRIPTION", "ONPREM_SUPPORT", "HYBRID_PORTABLE", "HYBRID_MIGRATION_RAMP", "SUPPORT_BASIC", "SUPPORT_PREMIUM", "SUPPORT_ENTERPRISE", "PROFESSIONAL_SERVICES", "TRAINING", "ADD_ON_API", "ADD_ON_STORAGE", "ADD_ON_ANALYTICS", "ADD_ON_SECURITY", "ADD_ON_INTEGRATION", "HARDWARE", "CUSTOM"];
export const productDtoBillingFrequencyValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductDto"]["billingFrequency"]> = ["MONTHLY", "QUARTERLY", "ANNUAL", "ONE_TIME"];
export const productDtoCategoryValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductDto"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const productDtoProductTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductDto"]["productType"]> = ["SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "SAAS_USAGE_METERED", "SAAS_FLAT_RATE", "ONPREM_PERPETUAL", "ONPREM_CORE", "ONPREM_SUBSCRIPTION", "ONPREM_SUPPORT", "HYBRID_PORTABLE", "HYBRID_MIGRATION_RAMP", "SUPPORT_BASIC", "SUPPORT_PREMIUM", "SUPPORT_ENTERPRISE", "PROFESSIONAL_SERVICES", "TRAINING", "ADD_ON_API", "ADD_ON_STORAGE", "ADD_ON_ANALYTICS", "ADD_ON_SECURITY", "ADD_ON_INTEGRATION", "HARDWARE", "CUSTOM"];
export const productDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductDto"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const productOptionDtoAdjustmentTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductOptionDto"]["adjustmentType"]> = ["ABSOLUTE", "PERCENTAGE"];
export const productOptionGroupDtoSelectionTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductOptionGroupDto"]["selectionType"]> = ["SINGLE", "MULTIPLE", "REQUIRED_SINGLE"];
export const productRelationshipDtosCreateEligibilityRequestLifecycleActionValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductRelationshipDtosCreateEligibilityRequest"]["lifecycleAction"]> = ["RENEW", "AMEND", "UPGRADE", "DOWNGRADE", "SWAP", "CANCEL", "CONVERT"];
export const productRelationshipDtosCreateRelationshipRequestRelationshipTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["ProductRelationshipDtosCreateRelationshipRequest"]["relationshipType"]> = ["UPGRADE", "DOWNGRADE", "SWAP", "SUCCESSOR", "ADD_ON_OF", "MAINTENANCE_FOR", "COMPOSITION"];
export const publishedProductDtoBillingFrequencyValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PublishedProductDto"]["billingFrequency"]> = ["MONTHLY", "QUARTERLY", "ANNUAL", "ONE_TIME"];
export const publishedProductDtoCategoryValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PublishedProductDto"]["category"]> = ["SUBSCRIPTION", "LICENSE", "SUPPORT", "SERVICES", "ADD_ON"];
export const publishedProductDtoProductTypeValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PublishedProductDto"]["productType"]> = ["SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "SAAS_USAGE_METERED", "SAAS_FLAT_RATE", "ONPREM_PERPETUAL", "ONPREM_CORE", "ONPREM_SUBSCRIPTION", "ONPREM_SUPPORT", "HYBRID_PORTABLE", "HYBRID_MIGRATION_RAMP", "SUPPORT_BASIC", "SUPPORT_PREMIUM", "SUPPORT_ENTERPRISE", "PROFESSIONAL_SERVICES", "TRAINING", "ADD_ON_API", "ADD_ON_STORAGE", "ADD_ON_ANALYTICS", "ADD_ON_SECURITY", "ADD_ON_INTEGRATION", "HARDWARE", "CUSTOM"];
export const publishedProductDtoStatusValues: ReadonlyArray<FlattenedDeepRequired<components>["schemas"]["PublishedProductDto"]["status"]> = ["DRAFT", "ACTIVE", "DEPRECATED", "RETIRED"];
export const supplierFeedDtosExistingCatalogStateFieldOwnershipValues: ReadonlyArray<NonNullable<FlattenedDeepRequired<components>["schemas"]["SupplierFeedDtosExistingCatalogState"]["fieldOwnership"]>[string]> = ["SUPPLIER_OWNED", "LOCALLY_OWNED"];
