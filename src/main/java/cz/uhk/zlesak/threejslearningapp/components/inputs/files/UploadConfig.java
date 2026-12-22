package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The web server's own limits for a file sent as a form. Our upload fields send the file as it is, but
 * the browser component and {@link LimitedUploadHandler} support forms too.
 */
@Configuration
class UploadConfig {

    /**
     * Replaces Spring Boot's defaults of 1 MB for a file and 10 MB for a request. They apply although
     * Vaadin sets none on its own servlet: its requests come through Spring's servlet, and the security
     * filters have the form read there. The single file has no tighter limit here, because
     * {@link LimitedUploadHandler} checks it and can tell the user.
     */
    @Bean
    MultipartConfigElement formLimits() {
        return new MultipartConfigElement("", UploadLimits.MAX_REQUEST_BYTES, UploadLimits.MAX_REQUEST_BYTES, 0);
    }
}
