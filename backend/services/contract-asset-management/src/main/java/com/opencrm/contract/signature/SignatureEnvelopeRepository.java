package com.opencrm.contract.signature;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SignatureEnvelopeRepository extends JpaRepository<SignatureEnvelope, Long> {

    Optional<SignatureEnvelope> findByUuid(String uuid);
}
