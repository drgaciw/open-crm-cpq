package com.opencrm.crm.activity;

import com.opencrm.common.entity.BaseEntity;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.contact.Contact;
import com.opencrm.crm.contact.ContactRepository;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Characterization: a missing parent is not found, a deleted parent is refused. Organization missing and
 * contact deleted are already in {@link ActivityServiceTest}; these are the remaining cases.
 */
@ExtendWith(MockitoExtension.class)
class ActivityParentRulesTest {

    @Mock
    private ActivityRepository activities;
    @Mock
    private OrganizationRepository organizations;
    @Mock
    private ContactRepository contacts;
    @Mock
    private DealRepository deals;

    private ActivityService service;

    @BeforeEach
    void setUp() {
        service = new ActivityService(activities, organizations, contacts, deals);
    }

    @Test
    void aMissingContactIsNotFound() {
        when(contacts.findById(4L)).thenReturn(Optional.empty());
        assertMissing("Contact", null, 4L, null);
    }

    @Test
    void aMissingDealIsNotFound() {
        when(deals.findById(9L)).thenReturn(Optional.empty());
        assertMissing("Deal", null, null, 9L);
    }

    @Test
    void aDeletedOrganizationIsRejected() {
        when(organizations.findById(7L)).thenReturn(Optional.of(deleted(new Organization())));
        assertDeleted("organization", 7L, null, null);
    }

    @Test
    void aDeletedDealIsRejected() {
        when(deals.findById(9L)).thenReturn(Optional.of(deleted(new Deal())));
        assertDeleted("deal", null, null, 9L);
    }

    @Test
    void timelineRefusesADeletedParentAndReadsNoRows() {
        when(deals.findById(9L)).thenReturn(Optional.of(deleted(new Deal())));

        BusinessException ex = catchThrowableOfType(BusinessException.class,
                () -> service.timeline(null, null, 9L, null, PageRequest.of(0, 20)));

        assertThat(ex.getErrorCode()).isEqualTo("ACTIVITY_PARENT_DELETED");
        verifyNoInteractions(activities);
    }

    private void assertMissing(String resource, Long organizationId, Long contactId, Long dealId) {
        ResourceNotFoundException ex = catchThrowableOfType(ResourceNotFoundException.class,
                () -> service.create(note(organizationId, contactId, dealId)));
        assertThat(ex).hasMessageContaining(resource);
        verify(activities, never()).save(any());
    }

    private void assertDeleted(String resource, Long organizationId, Long contactId, Long dealId) {
        BusinessException ex = catchThrowableOfType(BusinessException.class,
                () -> service.create(note(organizationId, contactId, dealId)));
        assertThat(ex.getErrorCode()).isEqualTo("ACTIVITY_PARENT_DELETED");
        assertThat(ex).hasMessage("Cannot link an activity to a deleted " + resource);
        verify(activities, never()).save(any());
    }

    private static ActivityCreateRequest note(Long organizationId, Long contactId, Long dealId) {
        return ActivityCreateRequest.builder().type(ActivityType.NOTE).body("A note")
                .organizationId(organizationId).contactId(contactId).dealId(dealId).build();
    }

    private static <T extends BaseEntity> T deleted(T entity) {
        entity.setDeleted(true);
        return entity;
    }
}
