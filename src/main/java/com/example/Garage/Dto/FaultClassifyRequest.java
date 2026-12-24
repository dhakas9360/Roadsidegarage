package com.example.Garage.Dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class FaultClassifyRequest {
    @NotBlank
    @Size(max = 500, message = "Please keep the description under 500 characters")
    private String description;
}
