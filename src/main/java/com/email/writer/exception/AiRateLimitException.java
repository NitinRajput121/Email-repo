package com.email.writer.exception;

public class AiRateLimitException extends RuntimeException {

    private final String providerResponse;

    public AiRateLimitException(String message, String providerResponse) {
        super(message);
        this.providerResponse = providerResponse;
    }

    public String getProviderResponse() {
        return providerResponse;
    }
}
