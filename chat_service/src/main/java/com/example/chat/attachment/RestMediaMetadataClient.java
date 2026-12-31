package com.example.chat.attachment;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.example.chat.exception.ChatException;

/**
 * Fetches image metadata from media-service by forwarding the caller's bearer token so
 * media-service enforces its own JWT and group-membership checks.
 */
@Component
public class RestMediaMetadataClient implements MediaMetadataClient {
    private final RestClient restClient;

    public RestMediaMetadataClient(@Value("${chat.media.base-url:http://localhost:8088}") String baseUrl) {
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .build();
    }

    @Override
    public MediaMetadata fetchMetadata(UUID mediaId, String bearerToken) {
        try {
            MediaMetadata metadata = restClient.get()
                    .uri("/api/media/{mediaId}", mediaId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                    .retrieve()
                    .body(MediaMetadata.class);
            if (metadata == null) {
                throw new ChatException(HttpStatus.NOT_FOUND, "ATTACHMENT_NOT_FOUND",
                        "Attachment metadata was not found");
            }
            return metadata;
        } catch (HttpClientErrorException.NotFound exception) {
            throw new ChatException(HttpStatus.NOT_FOUND, "ATTACHMENT_NOT_FOUND",
                    "Attachment was not found");
        } catch (HttpClientErrorException.Forbidden | HttpClientErrorException.Unauthorized exception) {
            throw new ChatException(HttpStatus.FORBIDDEN, "ATTACHMENT_FORBIDDEN",
                    "You are not allowed to attach this media file");
        } catch (RestClientException exception) {
            throw new ChatException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_SERVICE_UNAVAILABLE",
                    "Media service is temporarily unavailable", exception);
        }
    }
}
