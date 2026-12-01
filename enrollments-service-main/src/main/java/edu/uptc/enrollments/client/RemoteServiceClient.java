package edu.uptc.enrollments.client;

import edu.uptc.enrollments.exception.DependencyUnavailableException;
import edu.uptc.enrollments.exception.ReferencedResourceNotFoundException;
import java.util.function.Supplier;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

abstract class RemoteServiceClient {

    private static final int MAX_ATTEMPTS = 2;

    protected <T> T executeWithRetry(Supplier<T> request,
                                     String notFoundMessage,
                                     String notFoundErrorType,
                                     String dependencyName) {
        for (int attempt = 1; ; attempt++) {
            try {
                return request.get();
            } catch (HttpClientErrorException.NotFound ex) {
                throw new ReferencedResourceNotFoundException(notFoundMessage, notFoundErrorType);
            } catch (HttpClientErrorException ex) {
                throw unexpectedResponse(dependencyName, ex.getStatusCode(), ex);
            } catch (HttpServerErrorException | ResourceAccessException ex) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw unavailable(dependencyName, ex);
                }
            }
        }
    }

    private DependencyUnavailableException unexpectedResponse(String dependencyName,
                                                              HttpStatusCode statusCode,
                                                              Throwable cause) {
        String message = "Unexpected response from " + dependencyName + ": " + statusCode.value();
        return new DependencyUnavailableException(message, cause);
    }

    private DependencyUnavailableException unavailable(String dependencyName, Throwable cause) {
        return new DependencyUnavailableException("Dependency unavailable: " + dependencyName, cause);
    }
}
