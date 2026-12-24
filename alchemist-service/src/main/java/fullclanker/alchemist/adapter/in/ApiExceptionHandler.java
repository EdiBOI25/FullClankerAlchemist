package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.ChatBusyException;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.exception.ChatToolFailedException;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.exception.ItemNotFoundException;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.exception.NewPairLimitException;
import fullclanker.alchemist.domain.exception.RecipeNotFoundException;
import fullclanker.alchemist.domain.exception.UsernameTakenException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;

import java.util.stream.Collectors;

@RestControllerAdvice
public class ApiExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	/** The user lookup itself failed (e.g. the database is locked), so the credentials were never checked. */
	@ExceptionHandler(AuthenticationServiceException.class)
	ProblemDetail handleAuthenticationService(AuthenticationServiceException exception) {
		log.error("Could not check credentials", exception);
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Could not check credentials, try again later");
	}

	@ExceptionHandler(AuthenticationException.class)
	ProblemDetail handleAuthentication() {
		return problem(HttpStatus.UNAUTHORIZED, "Invalid or missing credentials");
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied() {
		return problem(HttpStatus.FORBIDDEN, "Access denied");
	}

	@ExceptionHandler(UsernameTakenException.class)
	ProblemDetail handleUsernameTaken(UsernameTakenException exception) {
		return problem(HttpStatus.CONFLICT, exception.getMessage());
	}

	@ExceptionHandler(ChatBusyException.class)
	ProblemDetail handleChatBusy(ChatBusyException exception) {
		return problem(HttpStatus.CONFLICT, exception.getMessage());
	}

	@ExceptionHandler(ItemNotFoundException.class)
	ProblemDetail handleItemNotFound(ItemNotFoundException exception) {
		return problem(HttpStatus.NOT_FOUND, exception.getMessage());
	}

	@ExceptionHandler(RecipeNotFoundException.class)
	ProblemDetail handleRecipeNotFound(RecipeNotFoundException exception) {
		return problem(HttpStatus.NOT_FOUND, exception.getMessage());
	}

	@ExceptionHandler(NewPairLimitException.class)
	ProblemDetail handleNewPairLimit(NewPairLimitException exception) {
		return problem(HttpStatus.TOO_MANY_REQUESTS, exception.getMessage());
	}

	@ExceptionHandler(ItemGenerationException.class)
	ProblemDetail handleItemGeneration(ItemGenerationException exception) {
		return problem(HttpStatus.BAD_GATEWAY, exception.getMessage());
	}

	/** Carries the message's combines, so the player still learns what a combine made before the chat failed. */
	@ExceptionHandler(ChatFailedException.class)
	ProblemDetail handleChatFailed(ChatFailedException exception) {
		log.warn("Chat failed", exception);
		ProblemDetail problem = problem(HttpStatus.BAD_GATEWAY, exception.getMessage());
		problem.setProperty("combined", exception.combined());
		return problem;
	}

	/** A tool failed in a way the model can't fix (a bug, the database); the chat message fails. */
	@ExceptionHandler(ChatToolFailedException.class)
	ProblemDetail handleChatToolFailed(ChatToolFailedException exception) {
		log.error("Chat tool failed", exception);
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Chat failed, try again later");
	}

	/** The problem a chat stream's error event carries. */
	ProblemDetail chatStreamProblem(Throwable failure) {
		return switch (failure) {
			case ChatFailedException exception -> handleChatFailed(exception);
			case ChatToolFailedException exception -> handleChatToolFailed(exception);
			default -> {
				log.error("Chat stream failed", failure);
				yield problem(HttpStatus.INTERNAL_SERVER_ERROR, "Chat failed, try again later");
			}
		};
	}

	@ExceptionHandler(AiServiceUnavailableException.class)
	ProblemDetail handleAiServiceUnavailable(AiServiceUnavailableException exception) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
	}

	/** Qdrant or Ollama failed; the detail stays fixed, the cause goes to the log. */
	@ExceptionHandler(ItemSearchUnavailableException.class)
	ProblemDetail handleItemSearchUnavailable(ItemSearchUnavailableException exception) {
		log.warn("Item search unavailable: {}", exception.getMessage());
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "Item search is unavailable, try again later");
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleInvalidRequest(MethodArgumentNotValidException exception) {
		String fields = exception.getFieldErrors().stream()
				.map(error -> error.getField() + ": " + error.getDefaultMessage())
				.sorted()
				.collect(Collectors.joining("; "));
		return problem(HttpStatus.BAD_REQUEST, fields);
	}

	@ExceptionHandler(HandlerMethodValidationException.class)
	ProblemDetail handleInvalidMethodArgument(HandlerMethodValidationException exception) {
		return problem(HttpStatus.BAD_REQUEST, "Request fields must be valid");
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ProblemDetail handleConstraintViolation(ConstraintViolationException exception) {
		return problem(HttpStatus.BAD_REQUEST, "Request fields must be valid");
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ProblemDetail handleTypeMismatch() {
		return problem(HttpStatus.BAD_REQUEST, "Request fields must be valid");
	}

	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail handleIllegalArgument(IllegalArgumentException exception) {
		return problem(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ProblemDetail handleUnreadableRequest(HttpMessageNotReadableException exception) {
		return problem(HttpStatus.BAD_REQUEST, "Request body must be valid JSON");
	}

	private ProblemDetail problem(HttpStatus status, String detail) {
		return ProblemDetail.forStatusAndDetail(status, detail);
	}

}
