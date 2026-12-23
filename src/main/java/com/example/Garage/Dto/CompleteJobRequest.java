package com.example.Garage.Dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class CompleteJobRequest {
    /** the 4-digit code the customer reads out once the job is done */
    @NotBlank(message = "Ask the customer for their 4-digit completion code")
    @Pattern(regexp = "^\\d{4}$", message = "The completion code is 4 digits")
    private String code;
}
