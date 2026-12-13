package Tenant.Owner.Management.TOM.DTO;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class LoginRequest {
    @NotBlank(message = "email must not be blank")
    @Size(max = 255, message = "email must be 255 characters or fewer")
    private String email;
    @NotBlank(message = "password must not be blank")
    @Size(max = 255, message = "password must be 255 characters or fewer")
    private String password;
}