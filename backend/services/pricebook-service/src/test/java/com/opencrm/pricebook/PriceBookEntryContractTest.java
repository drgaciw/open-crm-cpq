package com.opencrm.pricebook;

import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.pricebook.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
class PriceBookEntryContractTest {
    private static final String ENTRIES = "/api/v1/price-books/42/entries";
    private final PriceBookRepository books = mock(PriceBookRepository.class);
    private final PriceBookEntryRepository entries = mock(PriceBookEntryRepository.class);
    private final PriceBook book = PriceBook.builder().id(42L).versionNumber(7).build();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var service = new PriceBookService(books, entries, Mappers.getMapper(PriceBookMapper.class),
                mock(CostBookService.class), mock(OutboxEventPublisher.class));
        when(books.findWithLockByIdAndDeletedFalse(42L)).thenReturn(Optional.of(book));
        when(entries.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        mvc = MockMvcBuilders.standaloneSetup(new PriceBookController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void rejectsInvertedCreateDates() throws Exception {
        mvc.perform(post(ENTRIES).contentType(MediaType.APPLICATION_JSON).content("""
                {"productExternalId":"seat","listPrice":20,
                 "effectiveStartDate":"2028-03-01","effectiveEndDate":"2028-02-29"}
                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));
        verify(entries, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"effectiveEndDate\":\"2028-02-28\"}", "{\"effectiveStartDate\":\"2028-04-01\"}"})
    void rejectsInvertedPartialUpdate(String request) throws Exception {
        var entry = PriceBookEntry.builder().id(5L).priceBook(book).productExternalId("seat")
                .listPrice(BigDecimal.TEN).effectiveStartDate(LocalDate.of(2028, 2, 29))
                .effectiveEndDate(LocalDate.of(2028, 3, 31)).build();
        when(entries.findByIdAndPriceBookIdAndDeletedFalse(5L, 42L)).thenReturn(Optional.of(entry));
        mvc.perform(put(ENTRIES + "/5").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_DATE_RANGE"));
        assertThat(entry.getEffectiveStartDate()).isEqualTo(LocalDate.of(2028, 2, 29));
        assertThat(entry.getEffectiveEndDate()).isEqualTo(LocalDate.of(2028, 3, 31));
        verify(entries, never()).save(any());
    }

    @Test
    void singleDayEntryIsValidUntilPublicationLocksTheVersion() throws Exception {
        String request = """
                {"productExternalId":"seat","listPrice":20.1234,"unitOfMeasure":"SEAT",
                 "effectiveStartDate":"2028-02-29","effectiveEndDate":"2028-02-29"}
                """;
        mvc.perform(post(ENTRIES).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.unitOfMeasure").value("SEAT"))
                .andExpect(jsonPath("$.data.listPrice").value(20.1234))
                .andExpect(jsonPath("$.data.effectiveStartDate").value("2028-02-29"))
                .andExpect(jsonPath("$.data.effectiveEndDate").value("2028-02-29"));
        when(books.save(book)).thenReturn(book);
        mvc.perform(post("/api/v1/price-books/42/publish"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.data.publishedAt").exists())
                .andExpect(jsonPath("$.data.versionNumber").value(7));
        mvc.perform(post(ENTRIES).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("PRICE_BOOK_PUBLISHED_IMMUTABLE"));
        verify(entries).save(any());
    }
}
