package com.example.demo.model;

public enum Status {
    Available,
    Injured,
    Suspended,
    Absent;

    @com.fasterxml.jackson.annotation.JsonCreator
    public static Status fromJson(String value) {
        return switch (value) {
            case "Disponible" -> Available;
            case "Blessé" -> Injured;
            case "Suspendu" -> Suspended;
            default -> valueOf(value);
        };
    }
}
