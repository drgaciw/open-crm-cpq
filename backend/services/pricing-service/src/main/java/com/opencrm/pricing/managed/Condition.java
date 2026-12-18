package com.opencrm.pricing.managed;

import java.util.List;

/**
 * Optional nested matcher. Groups use {@code ALL} or {@code ANY}. Leaves are {@code EQ}
 * on {@code PRODUCT}, {@code REGION}, {@code SEGMENT}, or {@code DEAL_TYPE}.
 */
public record Condition(String operator, String field, String value, List<Condition> children) {

    public Condition {
        children = children == null || children.isEmpty() ? null : List.copyOf(children);
    }
}
