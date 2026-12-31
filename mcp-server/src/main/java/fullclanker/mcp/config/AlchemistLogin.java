package fullclanker.mcp.config;

import fullclanker.mcp.dto.UserDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Checks every login with alchemist-service; nothing is cached, so a changed password counts at once. */
@Component
public class AlchemistLogin implements AuthenticationProvider {

	private static final Logger log = LoggerFactory.getLogger(AlchemistLogin.class);

	private final RestClient client;

	public AlchemistLogin(@Qualifier("alchemistLoginClient") RestClient client) {
		this.client = client;
	}

	@Override
	public Authentication authenticate(Authentication login) {
		String password = login.getCredentials().toString();
		try {
			UserDto user = client.get().uri("/auth/me")
					.headers(headers -> headers.setBasicAuth(login.getName(), password, StandardCharsets.UTF_8))
					.exchange((request, response) -> loggedInUser(response));
			return UsernamePasswordAuthenticationToken.authenticated(user.username(), null, List.of());
		} catch (ResourceAccessException e) {
			throw unavailable(String.valueOf(e.getCause()));
		}
	}

	@Override
	public boolean supports(Class<?> authentication) {
		return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
	}

	/** The exceptions thrown here end up in the span, so none may quote the answer's body. */
	private static UserDto loggedInUser(ConvertibleClientHttpResponse response) throws IOException {
		HttpStatusCode status = response.getStatusCode();
		if (status.isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
			throw new BadCredentialsException("Invalid or missing credentials");
		}
		if (!status.isSameCodeAs(HttpStatus.OK)) {
			throw unavailable("status " + status.value());
		}
		UserDto user;
		try {
			user = response.bodyTo(UserDto.class);
		} catch (RuntimeException e) {
			throw unavailable("unreadable body, " + NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
		}
		if (user == null || user.username() == null || user.username().isBlank()) {
			throw unavailable("no username in the body");
		}
		return user;
	}

	private static AuthenticationServiceException unavailable(String reason) {
		log.warn("Could not check a login with alchemist-service: {}", reason);
		return new AuthenticationServiceException("The game is unavailable, try again later");
	}

}
