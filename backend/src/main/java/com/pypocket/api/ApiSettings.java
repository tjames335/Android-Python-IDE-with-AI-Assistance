package com.pypocket.api;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("pypocket")
public record ApiSettings(
    @NotBlank String geminiApiKey,
    @NotBlank String firebaseProjectId,
    @NotBlank String firebaseAppId,
    @NotEmpty Set<String> allowedModels,
    @Min(1) int requestsPerMinute,
    @Min(1) int requestsPerHour,
    @Min(1) int maxConcurrentStreams
) {
    // Never let a configuration object's log output disclose credentials.
    @Override public String toString() { return "ApiSettings[redacted]"; }
}
