package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.model.Recipe;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface RecipeRepository extends JpaRepository<Recipe, Long> {
	List<Recipe> findAllByOrderByIdAsc();

	/** The recipes whose two inputs and result are all in the user's collection, oldest first. */
	@Query("""
			with owned as (select ui.item.id as id from UserItem ui where ui.user.username = :username)
			select r from Recipe r
			where r.itemA.id in (select o.id from owned o)
			  and r.itemB.id in (select o.id from owned o)
			  and r.result.id in (select o.id from owned o)
			order by r.id""")
	List<Recipe> findAllOwnedBy(String username);

	@EntityGraph(attributePaths = {"result", "result.tags"})
	Optional<Recipe> findByItemA_IdAndItemB_Id(Long itemAId, Long itemBId);
}
