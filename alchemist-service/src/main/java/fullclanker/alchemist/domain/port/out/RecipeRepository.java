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
			select r from Recipe r
			where r.itemA.id in (select ua.item.id from UserItem ua where ua.user.username = :username)
			  and r.itemB.id in (select ub.item.id from UserItem ub where ub.user.username = :username)
			  and r.result.id in (select ur.item.id from UserItem ur where ur.user.username = :username)
			order by r.id""")
	List<Recipe> findAllOwnedBy(String username);

	/** The recipes that make the item, then those that use it, each part by id; a recipe that does both is listed once, in the first part. */
	@Query("""
			select r from Recipe r
			where r.result.id = :itemId or r.itemA.id = :itemId or r.itemB.id = :itemId
			order by case when r.result.id = :itemId then 0 else 1 end, r.id""")
	List<Recipe> findAllInvolving(Long itemId);

	/** {@link #findAllInvolving}, keeping only recipes whose two inputs and result are all in the user's collection. */
	@Query("""
			select r from Recipe r
			where (r.result.id = :itemId or r.itemA.id = :itemId or r.itemB.id = :itemId)
			  and r.itemA.id in (select ua.item.id from UserItem ua where ua.user.username = :username)
			  and r.itemB.id in (select ub.item.id from UserItem ub where ub.user.username = :username)
			  and r.result.id in (select ur.item.id from UserItem ur where ur.user.username = :username)
			order by case when r.result.id = :itemId then 0 else 1 end, r.id""")
	List<Recipe> findAllOwnedByInvolving(String username, Long itemId);

	@EntityGraph(attributePaths = {"result", "result.tags", "result.discoveredBy"})
	Optional<Recipe> findByItemA_IdAndItemB_Id(Long itemAId, Long itemBId);
}
