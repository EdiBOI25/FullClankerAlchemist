package fullclanker.mcp.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestHeaderRequestMatcher;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

@Configuration
public class SecurityConfig {

	/** Stops startup on a blank address, which Spring takes as "listen on every interface". */
	public SecurityConfig(@Value("${server.address}") String address) {
		if (address.isBlank()) {
			throw new IllegalStateException("SERVER_ADDRESS (server.address) must look like 127.0.0.1, got '" + address + "'");
		}
	}

	/** HTTP Basic on every request except health, checked by {@link AlchemistLogin}. Browsers, which send an Origin header, are refused everywhere. */
	@Bean
	@ConditionalOnWebApplication
	public SecurityFilterChain securityFilterChain(HttpSecurity http, JsonMapper json) throws Exception {
		AuthenticationEntryPoint loginFailed = (request, response, exception) -> {
			if (exception instanceof AuthenticationServiceException) {
				write(response, json, HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
			} else {
				response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"FullClankerAlchemist\", charset=\"UTF-8\"");
				write(response, json, HttpStatus.UNAUTHORIZED, "Invalid or missing credentials");
			}
		};
		return http
				// No CSRF token: MCP clients can't get one. The Origin rule below refuses cross-site browser POSTs instead.
				.csrf(csrf -> csrf.disable())
				.logout(logout -> logout.disable())
				.requestCache(cache -> cache.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.httpBasic(basic -> basic.authenticationEntryPoint(loginFailed))
				.exceptionHandling(exceptions -> exceptions
						.authenticationEntryPoint(loginFailed)
						.accessDeniedHandler((request, response, exception) ->
								write(response, json, HttpStatus.FORBIDDEN, "Access denied")))
				.authorizeHttpRequests(requests -> requests
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						.requestMatchers(new RequestHeaderRequestMatcher(HttpHeaders.ORIGIN)).denyAll()
						.requestMatchers(EndpointRequest.to(HealthEndpoint.class)).permitAll()
						.anyRequest().authenticated())
				.build();
	}

	private static void write(HttpServletResponse response, JsonMapper json, HttpStatus status, String detail) throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
	}

}
