package com.sovereignrescue.clonerecovery.web.dto;

import jakarta.validation.constraints.NotBlank;

public record CaptureRequest(@NotBlank String applicationId, String manifestDirectory) {
}
