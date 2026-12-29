package com.sovereignrescue.clonerecovery.web.dto;

import jakarta.validation.constraints.NotBlank;

public record AutomatedRunRequest(@NotBlank String applicationId, String manifestDirectory, @NotBlank String approver) {
}
