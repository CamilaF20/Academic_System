package edu.uptc.enrollments.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import edu.uptc.enrollments.client.CourseCatalogClient;
import edu.uptc.enrollments.client.RemoteServicesProperties;
import edu.uptc.enrollments.client.StudentDirectoryClient;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class RemoteServicesClientConfigurationTest {

    @Autowired
    private StudentDirectoryClient studentDirectoryClient;

    @Autowired
    private CourseCatalogClient courseCatalogClient;

    @Autowired
    private RemoteServicesProperties properties;

    @Test
    void remoteClientsAndPropertiesAreConfiguredFromApplicationYaml() {
        assertNotNull(studentDirectoryClient);
        assertNotNull(courseCatalogClient);
        assertEquals("http://localhost:8081", properties.students().baseUrl());
        assertEquals("http://localhost:8082", properties.subjects().baseUrl());
        assertEquals(Duration.ofSeconds(2), properties.students().connectTimeout());
        assertEquals(Duration.ofSeconds(2), properties.subjects().readTimeout());
    }
}
