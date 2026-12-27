package vn.mini.bank.interbank.api;

import java.util.UUID;

record FailedInterbankBody(
        String code, String message, String correlationId, UUID transferRef, String status) {}
