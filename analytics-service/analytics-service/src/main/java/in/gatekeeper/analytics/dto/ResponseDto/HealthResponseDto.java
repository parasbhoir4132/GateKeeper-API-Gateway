package in.gatekeeper.analytics.dto.ResponseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

@AllArgsConstructor
@Getter
@Setter
public class HealthResponseDto {

    private String serviceName;
    private String serviceDescription;
    private String status;
}
