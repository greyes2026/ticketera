package com.ticketera.eventos.domain;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "participants")
public class Participant {
    
    @Id
    private UUID id;
    
    @Column(nullable = false)
    private String name;
    
    @Column(nullable = false, unique = true)
    private String normalizedName;
    
    public Participant() {}
    
    public Participant(String name) {
        this.id = UUID.randomUUID();
        this.name = name.trim().replaceAll("\\s+", " ");
        this.normalizedName = normalizeName(name);
    }
    
    public static String normalizeName(String name) {
        if (name == null) {
            return null;
        }
        return name
            .trim()
            .replaceAll("\\s+", " ")
            .toLowerCase(java.util.Locale.ROOT);
    }
    
    public UUID getId() {
        return id;
    }
    
    public void setId(UUID id) {
        this.id = id;
    }
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getNormalizedName() {
        return normalizedName;
    }
    
    public void setNormalizedName(String normalizedName) {
        this.normalizedName = normalizedName;
    }
}
