package in.gatekeeper.management.dto.RequestDto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import lombok.Value;

@Getter
@Setter
public class HeaderRuleRequest {

    @NotBlank
    @Size(max=20)
    private String direction;

    @NotBlank
    @Size(max = 20)
    private String action;

    @NotBlank
    @Size(max = 20)
    private String headerName;

    @Size(max = 2000)
    private String headerValue;

}
