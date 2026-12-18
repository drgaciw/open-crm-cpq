package com.opencrm.pricing.renewal;

import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;

/**
 * Stateless preview of one renewal price. The resolver is not a Spring bean. This service writes nothing.
 */
@Service
public class RenewalResolveService {

    private final RenewalUpliftResolver resolver = new RenewalUpliftResolver();
    private final ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient;

    public RenewalResolveService(ObjectProvider<PriceBookAsOfClient> priceBookAsOfClient) {
        this.priceBookAsOfClient = priceBookAsOfClient;
    }

    static RenewalResolveService withoutPriceBookClient() {
        return withPriceBookAsOfClient(null);
    }

    static RenewalResolveService withPriceBookAsOfClient(PriceBookAsOfClient client) {
        return new RenewalResolveService(new SingleClientProvider(client));
    }

    public RenewalResolveResponse resolve(RenewalResolveRequest request) {
        rejectOutOfRangePercents(request);
        try {
            PriceBookAsOfClient client = priceBookAsOfClient == null ? null : priceBookAsOfClient.getIfAvailable();
            RenewalUpliftResult result = resolver.resolve(request.toUpliftRequest(), client);
            if (result.resolution() != RenewalUpliftResolution.PRICED
                    && result.resolution() != RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT
                    && result.resolution() != RenewalUpliftResolution.START_FROM_SCRATCH) {
                throw new BusinessException(
                        "Renewal price is unresolved",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        result.resolution().name());
            }
            return RenewalResolveResponse.previewOf(result);
        } catch (RenewalUpliftModeOutOfSliceException ex) {
            throw new BusinessException(
                    "Mode is outside this slice",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "MODE_OUT_OF_SLICE");
        } catch (BusinessException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ex.getMessage(), HttpStatus.BAD_REQUEST, "INVALID_RENEWAL_REQUEST");
        }
    }

    private static void rejectOutOfRangePercents(RenewalResolveRequest request) {
        if (request.rungs() == null) {
            return;
        }
        for (RenewalResolveRung rung : request.rungs()) {
            if (rung == null) {
                throw new BusinessException("Renewal rung must not be null",
                        HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
            }
            BigDecimal percent = rung.upliftPercentPoints();
            if (percent != null && (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)) {
                throw new BusinessException(
                        "Renewal uplift percent points must be between 0 and 100",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "VALIDATION_ERROR");
            }
        }
    }

    private record SingleClientProvider(PriceBookAsOfClient client) implements ObjectProvider<PriceBookAsOfClient> {
        @Override
        public PriceBookAsOfClient getObject(Object... args) throws BeansException {
            return client;
        }

        @Override
        public PriceBookAsOfClient getIfAvailable() throws BeansException {
            return client;
        }

        @Override
        public PriceBookAsOfClient getIfUnique() throws BeansException {
            return client;
        }

        @Override
        public PriceBookAsOfClient getObject() throws BeansException {
            return client;
        }

        @Override
        public Iterator<PriceBookAsOfClient> iterator() {
            return client == null ? List.<PriceBookAsOfClient>of().iterator() : List.of(client).iterator();
        }
    }
}
