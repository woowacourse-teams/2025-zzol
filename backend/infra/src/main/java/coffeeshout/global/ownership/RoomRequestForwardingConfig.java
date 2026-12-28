package coffeeshout.global.ownership;

import java.net.http.HttpClient;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class RoomRequestForwardingConfig implements WebMvcConfigurer {

    private final RoomOwnership roomOwnership;
    private final RoomForwardingProperties properties;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new RoomRequestForwardingInterceptor(roomOwnership, ownerClient()))
                .addPathPatterns("/rooms/**", "/minigames/**");
    }

    private RestClient ownerClient() {
        final JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build());
        requestFactory.setReadTimeout(properties.requestTimeout());
        requestFactory.enableCompression(false);
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
