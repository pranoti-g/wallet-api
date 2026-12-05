
package com.example.wallet.model;

import jakarta.persistence.*;

@Entity
public class IdempotencyRecord {

    @Id
    private String idempotencyKey;

    @Column(length = 255)
    private String requestFingerprint;

    @Column(nullable = false, length = 2000)
    private String responseJson;

    public IdempotencyRecord() {}

    public IdempotencyRecord(
            String idempotencyKey,
            String requestFingerprint,
            String responseJson) {

        this.idempotencyKey = idempotencyKey;
        this.requestFingerprint = requestFingerprint;
        this.responseJson = responseJson;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public String getResponseJson() {
        return responseJson;
    }
}
