package kz.iqadam.esyllabus.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String DIGITAL_UNIVERSITY_BEARER_SCHEME = "digitalUniversityBearer";

    @Bean
    OpenAPI esyllabusOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("ESyllabus API")
                        .version("v1")
                        .description("API for managing courses, syllabi, and library resources. "
                                + "Protected endpoints use Digital University Bearer JWT. "
                                + "Digital University opens the frontend at https://syllabus.astanait.edu.kz/#token=<JWT>. "
                                + "The frontend consumes and removes the URL fragment, then calls GET /api/me with Authorization: Bearer <JWT>. "
                                + "URL fragments are not sent to this API; query parameters are not accepted for authentication. "
                                + "Error responses contain code, message, details, timestamp, path, and requestId."))
                .components(new Components()
                        .addSecuritySchemes(DIGITAL_UNIVERSITY_BEARER_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .description("User JWT received by the frontend from Digital University. Send it in the Authorization header only.")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(DIGITAL_UNIVERSITY_BEARER_SCHEME));
    }
}
