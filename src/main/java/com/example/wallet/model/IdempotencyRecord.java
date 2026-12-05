package com.example.wallet.model;

import jakarta.persistence.*;

@Entity
public class IdempotencyRecord {
    @Id
    private String idempotencyKey;

    @Column(nullable = false, length = 2000)
    private String responseJson;

    public IdempotencyRecord() {}

    public IdempotencyRecord(String idempotencyKey, String responseJson) {
        this.idempotencyKey = idempotencyKey;
        this.responseJson = responseJson;
    }

    public String getIdempotencyKey() { return idempotencyKey; }
    public String getResponseJson() { return responseJson; }
}
