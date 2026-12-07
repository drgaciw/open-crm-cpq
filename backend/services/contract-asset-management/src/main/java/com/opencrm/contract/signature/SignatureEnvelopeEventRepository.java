package com.opencrm.contract.signature;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SignatureEnvelopeEventRepository extends JpaRepository<SignatureEnvelopeEvent, Long> {

    boolean existsByEnvelopeIdAndProviderEventId(Long envelopeId, String providerEventId);
}
