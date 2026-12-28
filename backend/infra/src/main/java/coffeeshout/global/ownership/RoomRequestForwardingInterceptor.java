package coffeeshout.global.ownership;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

@Slf4j
@RequiredArgsConstructor
public class RoomRequestForwardingInterceptor implements HandlerInterceptor {

    static final String FORWARDED_HEADER = "X-Room-Owner-Forwarded";

    private static final String JOIN_CODE = "joinCode";

    private final RoomOwnership roomOwnership;
    private final RestClient restClient;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        final String joinCode = joinCodeOf(request);
        if (!StringUtils.hasText(joinCode)
                || CorsUtils.isPreFlightRequest(request)
                || request.getHeader(FORWARDED_HEADER) != null
                || roomOwnership.owns(joinCode)) {
            return true;
        }
        final Optional<String> ownerUrl = roomOwnership.ownerUrl(joinCode);
        if (ownerUrl.isEmpty()) {
            return true;
        }
        forward(request, response, ownerUrl.get());
        return false;
    }

    private String joinCodeOf(HttpServletRequest request) {
        if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables
                && variables.get(JOIN_CODE) instanceof String joinCode) {
            return joinCode;
        }
        return request.getParameter(JOIN_CODE);
    }

    private void forward(HttpServletRequest request, HttpServletResponse response, String ownerUrl) throws IOException {
        final ServletServerHttpRequest original = new ServletServerHttpRequest(request);
        final String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
        final URI target = URI.create(ownerUrl + request.getRequestURI() + query);
        try {
            restClient
                    .method(original.getMethod())
                    .uri(target)
                    .headers(headers -> {
                        headers.addAll(original.getHeaders());
                        headers.remove(HttpHeaders.TRANSFER_ENCODING);
                        headers.set(FORWARDED_HEADER, "1");
                    })
                    .body(request.getInputStream().readAllBytes())
                    .exchange((ignored, owner) -> copy(owner, response));
        } catch (ResourceAccessException e) {
            log.warn("방을 가진 인스턴스로 요청을 넘기지 못했습니다: target={}", target, e);
            response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
        }
    }

    private Void copy(ClientHttpResponse owner, HttpServletResponse response) throws IOException {
        final byte[] body = owner.getBody().readAllBytes();
        response.setStatus(owner.getStatusCode().value());
        owner.getHeaders().forEach((name, values) -> {
            if (HttpHeaders.TRANSFER_ENCODING.equalsIgnoreCase(name) || HttpHeaders.CONNECTION.equalsIgnoreCase(name)) {
                return;
            }
            response.setHeader(name, values.getFirst());
            values.stream().skip(1).forEach(value -> response.addHeader(name, value));
        });
        response.getOutputStream().write(body);
        return null;
    }
}
