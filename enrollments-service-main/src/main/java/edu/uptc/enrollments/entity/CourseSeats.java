package edu.uptc.enrollments.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Check;

/** Available seats for a course, maintained in the enrollments database. */
@Entity
@Table(name = "course_seats")
@Check(constraints = "capacity >= 0 AND seats_left >= 0 AND seats_left <= capacity")
public class CourseSeats {

    @Id
    @Column(name = "course_id", nullable = false)
    private Long courseId;

    @Column(nullable = false)
    private Integer capacity;

    @Column(name = "seats_left", nullable = false)
    private Integer seatsLeft;

    public CourseSeats() {
    }

    public CourseSeats(Long courseId, Integer capacity, Integer seatsLeft) {
        this.courseId = courseId;
        this.capacity = capacity;
        this.seatsLeft = seatsLeft;
    }

    public Long getCourseId() {
        return courseId;
    }

    public void setCourseId(Long courseId) {
        this.courseId = courseId;
    }

    public Integer getCapacity() {
        return capacity;
    }

    public void setCapacity(Integer capacity) {
        this.capacity = capacity;
    }

    public Integer getSeatsLeft() {
        return seatsLeft;
    }

    public void setSeatsLeft(Integer seatsLeft) {
        this.seatsLeft = seatsLeft;
    }
}
