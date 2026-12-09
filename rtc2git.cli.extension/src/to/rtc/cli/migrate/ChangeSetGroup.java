package to.rtc.cli.migrate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Change sets of one component that had to be accepted together and so become a single commit. Typically work done
 * on another stream in parallel plus the change set that merged it: accepted one at a time the first ones conflict,
 * delivered together (as they reached the stream) they do not.
 * <p>
 * The commit gets the author and creation date of the first change set, the completion date of the last one, every
 * distinct comment (one per line) and all work items.
 */
public final class ChangeSetGroup implements ChangeSet {
	private final List<? extends ChangeSet> members;

	public ChangeSetGroup(List<? extends ChangeSet> members) {
		if (members.isEmpty()) {
			throw new IllegalArgumentException("a change set group needs at least one change set");
		}
		this.members = Collections.unmodifiableList(new ArrayList<ChangeSet>(members));
	}

	public List<? extends ChangeSet> getMembers() {
		return members;
	}

	private ChangeSet first() {
		return members.get(0);
	}

	private ChangeSet last() {
		return members.get(members.size() - 1);
	}

	@Override
	public String getComment() {
		Set<String> comments = new LinkedHashSet<String>();
		for (ChangeSet member : members) {
			String comment = member.getComment();
			if (comment != null && !comment.trim().isEmpty()) {
				comments.add(comment.trim());
			}
		}
		return String.join("\n", comments);
	}

	@Override
	public String getCreatorName() {
		return first().getCreatorName();
	}

	@Override
	public String getEmailAddress() {
		return first().getEmailAddress();
	}

	@Override
	public String getCreatorUserId() {
		return first().getCreatorUserId();
	}

	@Override
	public long getCreationDate() {
		return first().getCreationDate();
	}

	@Override
	public long getLastChangeDate() {
		return last().getLastChangeDate();
	}

	@Override
	public List<WorkItem> getWorkItems() {
		Map<Long, WorkItem> workItems = new LinkedHashMap<Long, WorkItem>();
		for (ChangeSet member : members) {
			for (WorkItem workItem : member.getWorkItems()) {
				workItems.putIfAbsent(workItem.getNumber(), workItem);
			}
		}
		return new ArrayList<WorkItem>(workItems.values());
	}

	/**
	 * @return the UUID of the last change set, whose state the commit has
	 */
	@Override
	public String getUuid() {
		return last().getUuid();
	}

	@Override
	public List<String> getUuids() {
		List<String> uuids = new ArrayList<String>();
		for (ChangeSet member : members) {
			uuids.addAll(member.getUuids());
		}
		return uuids;
	}
}
