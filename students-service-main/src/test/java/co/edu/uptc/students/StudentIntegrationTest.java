package co.edu.uptc.students;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import co.edu.uptc.students.entity.Program;
import co.edu.uptc.students.entity.RecordStatus;
import co.edu.uptc.students.entity.Student;
import co.edu.uptc.students.repository.ProgramRepository;
import co.edu.uptc.students.repository.StudentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StudentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private StudentRepository studentRepository;

    @Autowired
    private ProgramRepository programRepository;

    @BeforeEach
    void cleanDatabase() {
        studentRepository.deleteAll();
        programRepository.deleteAll();
    }

    private Student saveStudent(String email) {
        Program program = programRepository.save(new Program(null, "Systems", "SYS-" + email));
        return studentRepository.save(new Student(null, "Laura", "Gomez", email, program));
    }

    @Test
    void delete_shouldMarkInactiveWithoutRemovingRow_andBeIdempotent() throws Exception {
        Student student = saveStudent("soft-delete@uptc.edu.co");

        mockMvc.perform(delete("/api/students/" + student.getId()))
                .andExpect(status().isNoContent());

        assertThat(studentRepository.findById(student.getId())).isPresent();
        assertThat(studentRepository.findById(student.getId()).orElseThrow().getStatus())
                .isEqualTo(RecordStatus.INACTIVE);

        mockMvc.perform(delete("/api/students/" + student.getId()))
                .andExpect(status().isNoContent());

        assertThat(studentRepository.count()).isEqualTo(1);
    }

    @Test
    void getById_shouldReturn200WithInactiveStatus_whenStudentIsInactive() throws Exception {
        Student student = saveStudent("inactive-read@uptc.edu.co");
        student.setStatus(RecordStatus.INACTIVE);
        studentRepository.save(student);

        mockMvc.perform(get("/api/students/" + student.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(student.getId()))
                .andExpect(jsonPath("$.status").value("INACTIVE"));
    }

    @Test
    void list_shouldHideInactiveStudents_andShowThemWithIncludeInactive() throws Exception {
        Student active = saveStudent("active@uptc.edu.co");
        Student inactive = saveStudent("inactive-list@uptc.edu.co");
        inactive.setStatus(RecordStatus.INACTIVE);
        studentRepository.save(inactive);

        mockMvc.perform(get("/api/students"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(active.getId()))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"));

        mockMvc.perform(get("/api/students").param("includeInactive", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[1].id").value(inactive.getId()))
                .andExpect(jsonPath("$.content[1].status").value("INACTIVE"));
    }
}
