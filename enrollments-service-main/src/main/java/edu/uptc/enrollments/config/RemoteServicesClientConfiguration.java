package edu.uptc.enrollments.config;

import edu.uptc.enrollments.client.CourseCatalogClient;
import edu.uptc.enrollments.client.RemoteServicesProperties;
import edu.uptc.enrollments.client.RemoteServicesProperties.RemoteServiceProperties;
import edu.uptc.enrollments.client.RestCourseCatalogClient;
import edu.uptc.enrollments.client.RestStudentDirectoryClient;
import edu.uptc.enrollments.client.StudentDirectoryClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Registers the RestClient beans used to validate enrollment references. */
@Configuration
@EnableConfigurationProperties(RemoteServicesProperties.class)
public class RemoteServicesClientConfiguration {

    @Bean
    StudentDirectoryClient studentDirectoryClient(RestClient.Builder restClientBuilder,
                                                  RemoteServicesProperties properties) {
        return new RestStudentDirectoryClient(buildRestClient(restClientBuilder, properties.students()));
    }

    @Bean
    CourseCatalogClient courseCatalogClient(RestClient.Builder restClientBuilder,
                                            RemoteServicesProperties properties) {
        return new RestCourseCatalogClient(buildRestClient(restClientBuilder, properties.subjects()));
    }

    private RestClient buildRestClient(RestClient.Builder restClientBuilder, RemoteServiceProperties properties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return restClientBuilder.clone()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }
}
