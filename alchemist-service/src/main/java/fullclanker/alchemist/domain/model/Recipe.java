package fullclanker.alchemist.domain.model;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "recipe",
		uniqueConstraints = @UniqueConstraint(columnNames = {"item_a_id", "item_b_id"}),
		check = @CheckConstraint(constraint = "item_a_id <= item_b_id"))
public class Recipe {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(optional = false)
	@JoinColumn(name = "item_a_id", nullable = false, options = "REFERENCES item (id)")
	private Item itemA;

	@ManyToOne(optional = false)
	@JoinColumn(name = "item_b_id", nullable = false, options = "REFERENCES item (id)")
	private Item itemB;

	@ManyToOne(optional = false)
	@JoinColumn(name = "result_id", nullable = false, options = "REFERENCES item (id)")
	private Item result;

	/** The user who first tried the pair; null for recipes from before #63. Never changes. */
	@ManyToOne
	@JoinColumn(name = "discovered_by", updatable = false, options = "REFERENCES user (id)")
	private User discoveredBy;

	protected Recipe() {
	}

	public Recipe(Item itemA, Item itemB, Item result) {
		this(itemA, itemB, result, null);
	}

	public Recipe(Item itemA, Item itemB, Item result, User discoveredBy) {
		if (itemA.getId() <= itemB.getId()) {
			this.itemA = itemA;
			this.itemB = itemB;
		} else {
			this.itemA = itemB;
			this.itemB = itemA;
		}
		this.result = result;
		this.discoveredBy = discoveredBy;
	}

	public Long getId() {
		return id;
	}

	public Item getItemA() {
		return itemA;
	}

	public Item getItemB() {
		return itemB;
	}

	public Item getResult() {
		return result;
	}

	public User getDiscoveredBy() {
		return discoveredBy;
	}

}