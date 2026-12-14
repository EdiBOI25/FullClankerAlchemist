package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.model.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

	/** The user's stored messages, oldest first. */
	List<ChatMessage> findByUser_IdOrderByIdAsc(Long userId);

	/** Deletes the user's stored messages in one statement. Call it inside a transaction. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("delete from ChatMessage m where m.user.id = :userId")
	void deleteAllByUserId(Long userId);

	/** The ids of the users who have stored messages. */
	@Query("select distinct m.user.id from ChatMessage m")
	List<Long> findUserIds();

}
