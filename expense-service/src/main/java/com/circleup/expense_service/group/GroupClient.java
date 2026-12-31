package com.circleup.expense_service.group;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;

/**
 * Asks group-service about groups, on behalf of the calling user: every request carries the
 * caller's own JWT, so group-service applies its usual rules to that user.
 *
 * <p>Results are never cached. Only two outcomes are not errors: the answer, or
 * {@link GroupNotAccessibleException} when group-service says 404. Anything else (timeouts,
 * refused connections, 5xx, 401/403, unreadable or incomplete bodies) fails closed with
 * {@link GroupServiceUnavailableException}.
 *
 * <p>Do not call this from inside a database transaction: a slow group-service would hold the
 * transaction and its connection open.
 */
public class GroupClient {

    private static final Logger log = LoggerFactory.getLogger(GroupClient.class);

    private final RestClient restClient;

    public GroupClient(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * GET /groups/{id}. group-service answers 404 both when the group does not exist and when
     * the caller is not a member; the two cases cannot be told apart.
     *
     * @throws GroupNotAccessibleException      group missing, or the caller is not a member
     * @throws GroupServiceUnavailableException group-service could not give a usable answer
     */
    public GroupView getGroup(UUID groupId, String bearerToken) {
        requireToken(bearerToken);

        GroupView group = call("GET /groups/{id}", () -> restClient.get()
                .uri("/groups/{id}", groupId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    HttpStatusCode status = response.getStatusCode();
                    if (status.value() == 404) {
                        throw new GroupNotAccessibleException();
                    }
                    requireSuccess("GET /groups/{id}", status);
                    return response.bodyTo(GroupView.class);
                }));

        if (group == null || !group.isComplete() || !groupId.equals(group.groupId())) {
            log.warn("group-service returned an incomplete or mismatched group for GET /groups/{id}");
            throw new GroupServiceUnavailableException();
        }
        return group;
    }

    private interface Call<T> {
        T run();
    }

    // Turns every transport or parsing failure into GroupServiceUnavailableException. Only the
    // exception type and status are logged: never the token, and never response bodies.
    private static <T> T call(String operation, Call<T> call) {
        try {
            return call.run();
        } catch (GroupNotAccessibleException | GroupServiceUnavailableException e) {
            throw e;
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("group-service call {} failed: {}", operation, e.getClass().getSimpleName());
            throw new GroupServiceUnavailableException(e);
        }
    }

    private static void requireSuccess(String operation, HttpStatusCode status) {
        if (!status.is2xxSuccessful()) {
            log.warn("group-service call {} answered HTTP {}", operation, status.value());
            throw new GroupServiceUnavailableException();
        }
    }

    // The caller is always authenticated by the time we get here; a missing token means
    // something is wrong inside this service, so fail closed instead of calling anonymously.
    private static void requireToken(String bearerToken) {
        if (!StringUtils.hasText(bearerToken)) {
            log.warn("No caller token available for a group-service call");
            throw new GroupServiceUnavailableException();
        }
    }
}
