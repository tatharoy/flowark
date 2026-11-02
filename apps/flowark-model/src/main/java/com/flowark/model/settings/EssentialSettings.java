package com.flowark.model.settings;

import com.flowark.model.enums.ThemeMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record EssentialSettings(
        @NotBlank @Size(max = 255) String productName,
        List<@NotBlank @Size(max = 255) String> teams,
        ThemeMode theme) {
}
