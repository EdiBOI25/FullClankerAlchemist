package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.model.Item;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ItemRepository extends JpaRepository<Item, Long> {

	Optional<Item> findByNameIgnoreCase(String name);

	@EntityGraph(attributePaths = {"tags", "discoveredBy"})
	List<Item> findAllByOrderByIdAsc();

	/** The items in the user's collection, oldest first. */
	@EntityGraph(attributePaths = {"tags", "discoveredBy"})
	@Query("select i from Item i where exists "
			+ "(select 1 from UserItem ui where ui.item = i and ui.user.username = :username) order by i.id")
	List<Item> findAllOwnedBy(String username);

	/** The ids of the items in the user's collection. */
	@Query("select ui.item.id from UserItem ui where ui.user.username = :username")
	List<Long> findIdsOwnedBy(String username);

	@EntityGraph(attributePaths = {"tags", "discoveredBy"})
	List<Item> findAllByIdIn(Collection<Long> ids);

	/** The items no recipe makes any more, without the base items. */
	@Query("select i.id from Item i where i.name not in :baseNames and i.id not in (select r.result.id from Recipe r)")
	List<Long> findIdsWithoutRecipe(Collection<String> baseNames);

}
