package com.ecommerce.gateway.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty (
        name = "app.security.jwt-filter.enabled",
        havingValue = "true",
        matchIfMissing = false // Set to true if you want it enabled by default unless explicitly turned off
)
@Slf4j
public class JwtGatewayFilter implements GlobalFilter, Ordered {

    private final JwtUtil jwtUtil;

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    private static final List<String> PUBLIC_URLS=List.of(
            "/api/v1/users/register"
            ,"/api/v1/users/login");

    public JwtGatewayFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @Override
    public int getOrder() {
        return 0;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        String method = exchange.getRequest().getMethod().name();
        if (PUBLIC_URLS.stream()
                .anyMatch(publicPath -> PATH_MATCHER.match(publicPath, path))) {
            return chain.filter(exchange);
        }
        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
	        log.error ("Invalid JWT Token / No token found {}", authHeader);
            return unauthorized(exchange);
        }
        String token = authHeader.substring(7);
        log.info("JWT Token is "+token);
        if( ! jwtUtil.validateToken(token) ){
            log.error ("Invalid JWT Token");
            return unauthorized(exchange);
        }

        String userId =  jwtUtil.getUserId(token);
        String  role   =  jwtUtil.getRole(token);

        log.info("User Id "+userId);
        log.info("Role "+role);
        if (!isAuthorized(role,path,method)){
            log.warn(
                    "Access denied: role={}, method={}, path={}",
                    role, method, path
            );
            return forbidden(exchange);
        }

        ServerHttpRequest modifiedRequest = exchange.getRequest().mutate().header("X-User-Id", userId).header("X-Role", role).build();


        return chain.filter(exchange.mutate().request(modifiedRequest).build());
    }

    private Mono<Void> forbidden(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        return exchange.getResponse().setComplete();
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange) {
      exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
      return exchange.getResponse().setComplete();
    }
    private static final Map<String, Map<String, List<String>>> ROLE_API_PERMISSIONS = Map.of(

            "ROLE_ADMIN", Map.of(
                    "GET", List.of(
                            "/api/products",
                            "/api/products/*",
                            "/api/inventory/*",
                            "/api/payments",
                            "/api/payments/**"
                    ),
                    "POST", List.of(
                            "/api/products",
                            "/api/inventory",
                            "/api/order",
                            "/api/payments",
                            "/api/payments/**"
                    ),
                    "PUT", List.of(
                            "/api/products"
                    ),
                    "DELETE", List.of(
                            "/api/products"
                    )
            ),

            "ROLE_USER", Map.of(
                    "GET", List.of(
                            "/api/products",
                            "/api/inventory/*",
                            "/api/payments",
                            "/api/payments/**"
                    ),
                    "POST", List.of(
                            "/api/order",
                            "/api/payments",
                            "/api/payments/**"
                    )
            )
    );




    private boolean isAuthorized(String role, String path, String method) {

        Map<String, List<String>> permissions = ROLE_API_PERMISSIONS.get(role);

        if (permissions == null) {
            log.warn("No permissions configured for role: {}", role);
            return false;
        }

        List<String> allowedPaths = permissions.get(method);

        if (allowedPaths == null) {
            log.warn("Method {} not allowed for role {}", method, role);
            return false;
        }

        boolean authorized = allowedPaths.stream()
                .anyMatch(pattern -> PATH_MATCHER.match(pattern, path));

        log.info(
                "Authorization result: role={}, method={}, path={}, allowed={}",
                role, method, path, authorized
        );

        return authorized;
    }
}
