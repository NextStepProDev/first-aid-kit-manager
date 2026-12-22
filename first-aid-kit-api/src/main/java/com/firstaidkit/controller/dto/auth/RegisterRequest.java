package com.firstaidkit.controller.dto.auth;

import com.firstaidkit.infrastructure.validation.ValidPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegisterRequest {

    @NotBlank(message = "Username is required")
    @Size(min = 5, max = 36, message = "Username must be between 5 and 36 characters")
    private String username;

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    private String email;

    @NotBlank(message = "Password is required")
    @Size(min = 8, max = 100, message = "Password must be between 8 and 100 characters")
    @ValidPassword
    private String password;

    @NotBlank(message = "Name is required")
    @Size(min = 2, max = 100, message = "Name must be between 2 and 100 characters")
    // It goes into the activation e-mail, sent to whatever address was typed: no links in it.
    @Pattern(regexp = "^(?!.*(?:\\.\\p{L}{2}|[@/:])).*$", message = "Name must not contain a web or e-mail address")
    private String name;

    @Pattern(regexp = "^(pl|en)$", message = "Language must be 'pl' or 'en'")
    private String language;
}
