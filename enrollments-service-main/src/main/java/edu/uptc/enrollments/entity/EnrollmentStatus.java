package edu.uptc.enrollments.entity;

import java.util.List;

public enum EnrollmentStatus {
    ACTIVE,
    CANCELLED,
    COMPLETED;

    private static final List<EnrollmentStatus> SEAT_CONSUMING_STATUSES = List.of(ACTIVE, COMPLETED);

    public static List<EnrollmentStatus> seatConsumingStatuses() {
        return SEAT_CONSUMING_STATUSES;
    }

    public boolean consumesSeat() {
        return SEAT_CONSUMING_STATUSES.contains(this);
    }
}
