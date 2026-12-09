package com.opencrm.crm.activity;

/**
 * Maps an activity entity to the API read model. Entities stay off the controller.
 */
public final class ActivityMapper {

    private ActivityMapper() {
    }

    public static ActivityDto toDto(Activity activity) {
        return buildDto(activity, activity.getBody());
    }

    /**
     * Maps an activity applying ADR-030 D-05 metadata-only default visibility: for ingested
     * {@code EMAIL}/{@code MEETING} rows with {@code bodyShared == false}, any viewer other than the
     * mailbox owner receives {@code body == null} while keeping metadata (subject, timestamps, refs).
     */
    public static ActivityDto toDtoForViewer(Activity activity, String viewerUserId) {
        String visibleBody = activity.getBody();
        if (isIngestedType(activity.getType())
                && !activity.isBodyShared()
                && activity.getOwnerUserId() != null
                && !activity.getOwnerUserId().equals(viewerUserId)) {
            visibleBody = null;
        }
        return buildDto(activity, visibleBody);
    }

    private static boolean isIngestedType(ActivityType type) {
        return type == ActivityType.EMAIL || type == ActivityType.MEETING;
    }

    private static ActivityDto buildDto(Activity activity, String body) {
        return ActivityDto.builder()
                .id(activity.getId())
                .uuid(activity.getUuid())
                .type(activity.getType())
                .subject(activity.getSubject())
                .body(body)
                .organizationId(activity.getOrganizationId())
                .contactId(activity.getContactId())
                .dealId(activity.getDealId())
                .authorId(activity.getAuthorId())
                .authorKind(activity.getAuthorKind())
                .dueAt(activity.getDueAt())
                .completedAt(activity.getCompletedAt())
                .occurredAt(activity.getOccurredAt())
                .emailThreadRef(activity.getEmailThreadRef())
                .calendarEventRef(activity.getCalendarEventRef())
                .ownerUserId(activity.getOwnerUserId())
                .bodyShared(activity.isBodyShared())
                .mailboxConnectionId(activity.getMailboxConnectionId())
                .createdAt(activity.getCreatedAt())
                .updatedAt(activity.getUpdatedAt())
                .build();
    }
}
