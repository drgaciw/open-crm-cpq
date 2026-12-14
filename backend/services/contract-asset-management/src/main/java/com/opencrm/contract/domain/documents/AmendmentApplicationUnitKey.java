package com.opencrm.contract.domain.documents;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class AmendmentApplicationUnitKey implements Serializable {
    @java.io.Serial
    private static final long serialVersionUID = 8656945904749133177L;

    private UUID documentId;
    private Integer unitNo;
}
