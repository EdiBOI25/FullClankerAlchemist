package fullclanker.alchemist.domain.model;

import fullclanker.alchemist.domain.dto.MaxCodePoints;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** One stored message of a user's chat conversation. */
@Entity
@Table(name = "chat_message")
public class ChatMessage {

	/** The most code points a stored message may have. */
	public static final int MAX_CONTENT = 4000;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(optional = false, fetch = FetchType.LAZY)
	@JoinColumn(name = "user_id", nullable = false, options = "REFERENCES user (id)")
	private User user;

	@Column(nullable = false)
	@Enumerated(EnumType.STRING)
	@NotNull
	private ChatRole role;

	@Column(nullable = false, length = MAX_CONTENT, check = @CheckConstraint(constraint = "length(content) between 1 and " + MAX_CONTENT))
	@NotBlank
	@MaxCodePoints(MAX_CONTENT)
	private String content;

	protected ChatMessage() {
	}

	public ChatMessage(User user, ChatRole role, String content) {
		this.user = user;
		this.role = role;
		this.content = content;
	}

	public ChatRole getRole() {
		return role;
	}

	public String getContent() {
		return content;
	}

}
