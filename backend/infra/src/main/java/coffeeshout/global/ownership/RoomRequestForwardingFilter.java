package coffeeshout.global.ownership;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriComponentsBuilder;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RoomRequestForwardingFilter extends OncePerRequestFilter {

    static final String FORWARDED_HEADER = "X-Room-Owner-Forwarded";

    private static final Pattern ROOM_PATH = Pattern.compile("^/rooms/([^/]+)(?:/.*)?$");
    private static final Set<String> ROOM_PATH_LITERALS =
            Set.of("nickname", "check-joinCode", "check-guestName", "minigames");
    private static final Set<String> UNFORWARDED_HEADERS = Set.of(
            "connection",
            "content-length",
            "expect",
            "host",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade");

    private final RoomOwnership roomOwnership;
    private final RoomForwardingProperties properties;
    private final HttpClient httpClient;

    public RoomRequestForwardingFilter(RoomOwnership roomOwnership, RoomForwardingProperties properties) {
        this.roomOwnership = roomOwnership;
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        final String joinCode = forwardableJoinCode(request);
        if (joinCode == null || roomOwnership.owns(joinCode)) {
            chain.doFilter(request, response);
            return;
        }
        final String ownerUrl = roomOwnership.ownerUrl(joinCode).orElse(null);
        if (ownerUrl == null) {
            chain.doFilter(request, response);
            return;
        }
        forward(request, response, ownerUrl, joinCode);
    }

    private String forwardableJoinCode(HttpServletRequest request) {
        if (request.getHeader(FORWARDED_HEADER) != null || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        final String path =
                request.getRequestURI().substring(request.getContextPath().length());
        final Matcher matcher = ROOM_PATH.matcher(path);
        if (matcher.matches() && !ROOM_PATH_LITERALS.contains(matcher.group(1))) {
            return matcher.group(1);
        }
        if (request.getQueryString() == null) {
            return null;
        }
        return UriComponentsBuilder.newInstance()
                .query(request.getQueryString())
                .build()
                .getQueryParams()
                .getFirst("joinCode");
    }

    private void forward(HttpServletRequest request, HttpServletResponse response, String ownerUrl, String joinCode)
            throws IOException {
        final String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
        final URI target = URI.create(ownerUrl + request.getRequestURI() + query);
        final HttpRequest.Builder forwarded = HttpRequest.newBuilder(target)
                .timeout(properties.requestTimeout())
                .method(
                        request.getMethod(),
                        BodyPublishers.ofByteArray(request.getInputStream().readAllBytes()))
                .header(FORWARDED_HEADER, "1");
        for (String name : Collections.list(request.getHeaderNames())) {
            if (UNFORWARDED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            for (String value : Collections.list(request.getHeaders(name))) {
                forwarded.header(name, value);
            }
        }
        try {
            final HttpResponse<byte[]> owner = httpClient.send(forwarded.build(), BodyHandlers.ofByteArray());
            response.setStatus(owner.statusCode());
            owner.headers().map().forEach((name, values) -> {
                if (!UNFORWARDED_HEADERS.contains(name.toLowerCase(Locale.ROOT)) && !name.startsWith(":")) {
                    values.forEach(value -> response.addHeader(name, value));
                }
            });
            response.getOutputStream().write(owner.body());
        } catch (IOException e) {
            log.warn("방을 가진 인스턴스로 요청을 넘기지 못했습니다: joinCode={}, target={}", joinCode, target, e);
            response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            response.sendError(HttpStatus.SERVICE_UNAVAILABLE.value());
        }
    }
}
