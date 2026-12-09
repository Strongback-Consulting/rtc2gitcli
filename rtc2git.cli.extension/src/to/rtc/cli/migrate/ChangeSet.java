package to.rtc.cli.migrate;

import java.util.List;

/**
 * Represents a change set
 *
 * @author florian.buehlmann
 * @author patrick.reinhart
 */
public interface ChangeSet {
	/**
	 * Returns the comment of the change set.
	 * 
	 * @return the changeset comment
	 */
	public String getComment();

	/**
	 * Returns the change set creator name.
	 * 
	 * @return the creator of the change set
	 */
	public String getCreatorName();

	/**
	 * Returns the email address of the change set creator.
	 * 
	 * @return the creator email address
	 */
	public String getEmailAddress();

	/**
	 * Returns the change set creation time stamp.
	 * 
	 * @return the creation date time stamp
	 */
	public long getCreationDate();

	/**
	 * Returns the list of all work items connected to that change set.
	 * 
	 * @return the referenced work items
	 */
	public List<WorkItem> getWorkItems();

	/**
	 * Returns when the change set was completed (used as commit date); defaults to the creation date.
	 *
	 * @return the completion time stamp
	 */
	default long getLastChangeDate() {
		return getCreationDate();
	}

	/**
	 * Returns the UUID of the change set in EWM, if known.
	 *
	 * @return the change set UUID or <code>null</code>
	 */
	default String getUuid() {
		return null;
	}

	/**
	 * Returns the UUIDs of all EWM change sets this commit stands for: usually just {@link #getUuid()}, several when
	 * change sets had to be accepted together (see {@link ChangeSetGroup}).
	 *
	 * @return the change set UUIDs in delivery order; empty if unknown
	 */
	default List<String> getUuids() {
		String uuid = getUuid();
		return uuid == null ? java.util.Collections.<String> emptyList() : java.util.Collections.singletonList(uuid);
	}

	/**
	 * Returns the user ID of the change set creator, if known.
	 *
	 * @return the creator user ID or <code>null</code>
	 */
	default String getCreatorUserId() {
		return null;
	}

	/**
	 * Represents a work item reference
	 */
	public interface WorkItem {
		/**
		 * Returns the unique number of the work item.
		 * 
		 * @return the work item number
		 */
		public long getNumber();

		/**
		 * Returns the work item description.
		 * 
		 * @return the work description
		 */
		public String getText();
	}
}
