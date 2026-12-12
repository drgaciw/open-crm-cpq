package com.opencrm.crm.architecture;

import com.tngtech.archunit.core.domain.JavaClass;

import java.util.Arrays;
import java.util.Set;

/** Package ownership for architecture tests. The legacy outbox bridge has no module. */
enum CrmModule {
    KERNEL("config", "api"),
    ACCOUNTS("organization", "contact", "merge", "territory", "duplicate", "partner"),
    PIPELINE("lead", "deal", "buyingrole", "event", "fx", "reforecast"),
    ENGAGEMENT("activity"),
    GUIDANCE("playbook", "guided", "recommendation"),
    RECORDS("fields", "fact", "audit", "consent", "retention");

    private static final String CRM_PACKAGE = "com.opencrm.crm";
    private static final String CRM_PACKAGE_PREFIX = CRM_PACKAGE + ".";

    private final Set<String> packages;

    CrmModule(String... packages) {
        this.packages = Set.of(packages);
    }

    static CrmModule of(JavaClass type) {
        return ofPackage(type.getPackageName());
    }

    static boolean isLegacyOutbox(JavaClass type) {
        return type.getName().equals(CRM_PACKAGE_PREFIX + "outbox.CrmDomainEvents");
    }

    static CrmModule ofPackage(String packageName) {
        if (packageName.equals(CRM_PACKAGE)) {
            return KERNEL;
        }
        if (!packageName.startsWith(CRM_PACKAGE_PREFIX)) {
            return null;
        }
        String featurePackage = packageName.substring(CRM_PACKAGE_PREFIX.length()).split("\\.", 2)[0];
        return Arrays.stream(values()).filter(module -> module.packages.contains(featurePackage))
                .findFirst().orElse(null);
    }
}
