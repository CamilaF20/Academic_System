package edu.uptc.enrollments.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Base URLs and timeouts for the services consulted during enrollment creation. */
@ConfigurationProperties(prefix = "clients")
public record RemoteServicesProperties(RemoteServiceProperties students, RemoteServiceProperties subjects) {

    /** Connection and read settings for one remote service. */
    public record RemoteServiceProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {
    }
}
