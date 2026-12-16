package com.st.deckpilot.ai;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.function.Supplier;

/** Shared HTTP setup and error mapping for the provider clients. */
final class HttpLlm {

    private HttpLlm() {
    }

    static RestClient client(String baseUrl, int timeoutSeconds) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(10_000);
        f.setReadTimeout(timeoutSeconds * 1000);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
    }

    /** Runs the call and turns HTTP failures into AiException. Never puts the API key in messages. */
    static <T> T call(String provider, Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            int s = e.getStatusCode().value();
            if (s == 429) {
                throw new AiException("rate_limited", provider + " free quota is used up for now", true);
            }
            if (s == 401 || s == 403) {
                throw new AiException("provider_auth", provider + " rejected the API key", true);
            }
            if (s >= 500) {
                throw new AiException("provider_down", provider + " is having problems (HTTP " + s + ")", true);
            }
            throw new AiException("provider_error", provider + " refused the request (HTTP " + s + ")", true);
        } catch (ResourceAccessException e) {
            throw new AiException("provider_down", provider + " did not answer in time", true);
        }
    }
}
