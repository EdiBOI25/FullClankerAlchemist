package fullclanker.alchemist.domain.port.in;

/** Rebuilds the item index from the DB when their counts differ. */
public interface SyncItemIndex {

	/** Logs failures instead of throwing them. */
	void sync();

}
