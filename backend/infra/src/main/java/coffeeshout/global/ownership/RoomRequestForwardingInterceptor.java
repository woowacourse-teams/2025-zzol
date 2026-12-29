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
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.UriComponentsBuilder;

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
        if (CorsUtils.isPreFlightRequest(request) || request.getHeader(FORWARDED_HEADER) != null) {
            return true;
        }
        final Optional<String> ownerUrl = joinCodeOf(request)
                .filter(joinCode -> !roomOwnership.owns(joinCode))
                .flatMap(roomOwnership::ownerUrl);
        if (ownerUrl.isEmpty()) {
            return true;
        }
        try {
            forward(request, response, ownerUrl.get());
        } catch (ResourceAccessException e) {
            log.warn("방을 가진 인스턴스로 요청을 넘기지 못했습니다: ownerUrl={}", ownerUrl.get(), e);
            response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        return false;
    }

    private Optional<String> joinCodeOf(HttpServletRequest request) {
        final Map<?, ?> pathVariables =
                (Map<?, ?>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (pathVariables != null && pathVariables.containsKey(JOIN_CODE)) {
            return Optional.of((String) pathVariables.get(JOIN_CODE));
        }
        return Optional.ofNullable(request.getParameter(JOIN_CODE));
    }

    private void forward(HttpServletRequest request, HttpServletResponse response, String ownerUrl) throws IOException {
        final ServletServerHttpRequest incoming = new ServletServerHttpRequest(request);
        final URI target = UriComponentsBuilder.fromUriString(ownerUrl)
                .path(request.getRequestURI())
                .query(request.getQueryString())
                .build(true)
                .toUri();
        restClient
                .method(incoming.getMethod())
                .uri(target)
                .headers(headers -> {
                    headers.addAll(incoming.getHeaders());
                    headers.remove(HttpHeaders.ORIGIN);
                    headers.remove(HttpHeaders.TRANSFER_ENCODING);
                    headers.set(FORWARDED_HEADER, "1");
                })
                .body(incoming.getBody().readAllBytes())
                .exchange((sent, owner) -> {
                    final ServletServerHttpResponse outgoing = new ServletServerHttpResponse(response);
                    outgoing.setStatusCode(owner.getStatusCode());
                    outgoing.getHeaders().addAll(owner.getHeaders());
                    outgoing.getHeaders().remove(HttpHeaders.TRANSFER_ENCODING);
                    outgoing.getHeaders().remove(HttpHeaders.CONNECTION);
                    return owner.getBody().transferTo(outgoing.getBody());
                });
    }
}
