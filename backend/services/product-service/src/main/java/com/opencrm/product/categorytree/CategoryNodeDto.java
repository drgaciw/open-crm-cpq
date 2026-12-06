package com.opencrm.product.categorytree;

import java.util.List;

public record CategoryNodeDto(Long id, Long parentId, String name, List<CategoryNodeDto> children) {
}
