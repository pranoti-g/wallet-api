package com.example.wallet.model;

import jakarta.persistence.*;

@Entity
public class Account {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String owner;

    @Column(nullable = false)
    private long balancePaise;

    public Account() {}

    public Account(String owner, long balancePaise) {
        this.owner = owner;
        this.balancePaise = balancePaise;
    }

    public Long getId() { return id; }
    public String getOwner() { return owner; }
    public long getBalancePaise() { return balancePaise; }
    public void setBalancePaise(long balancePaise) { this.balancePaise = balancePaise; }
}
