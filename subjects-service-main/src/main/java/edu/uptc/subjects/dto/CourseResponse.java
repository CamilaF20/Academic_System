package edu.uptc.subjects.dto;

import edu.uptc.subjects.entity.RecordStatus;
import io.swagger.v3.oas.annotations.media.Schema;

public record CourseResponse(
        @Schema(example = "7") Long id,
        @Schema(example = "4") Long subjectId,
        @Schema(example = "3") Long teacherId,
        @Schema(example = "Monday-Wednesday 8:00-10:00") String schedule,
        @Schema(example = "2026-2", pattern = "^\\d{4}-[1-9]$") String period,
        @Schema(example = "30") Integer capacity,
        @Schema(example = "ACTIVE") RecordStatus status) {

    public CourseResponse(Long id, Long subjectId, Long teacherId, String schedule, String period, Integer capacity) {
        this(id, subjectId, teacherId, schedule, period, capacity, RecordStatus.ACTIVE);
    }
}