package com.sovereignrescue.clonerecovery.web.dto;

import jakarta.validation.constraints.NotBlank;

public record ApprovalRequest(@NotBlank String approver, String note) {
}
