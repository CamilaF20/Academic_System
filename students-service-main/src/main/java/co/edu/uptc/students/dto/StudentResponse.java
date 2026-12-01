package co.edu.uptc.students.dto;

import co.edu.uptc.students.entity.RecordStatus;

public record StudentResponse(
        Long id,
        String firstName,
        String lastName,
        String email,
        Long programId,
        String photoUrl,
        String photoOriginalName,
        RecordStatus status) {

    public StudentResponse(Long id, String firstName, String lastName, String email, Long programId) {
        this(id, firstName, lastName, email, programId, null, null, RecordStatus.ACTIVE);
    }
}
