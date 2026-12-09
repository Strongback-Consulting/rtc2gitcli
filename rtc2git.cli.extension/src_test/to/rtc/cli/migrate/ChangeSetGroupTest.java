package to.rtc.cli.migrate;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * What the single commit of change sets accepted together is made of.
 */
public class ChangeSetGroupTest {

	@Test
	public void testCombinesMembers() {
		RtcChangeSet first = new RtcChangeSet("cs-1").setText("PL19494 edit 00570").setCreatorName("Gene")
				.setCreatorEMail("gene@example.com").setCreationDate(1000).addWorkItem(2512, "PL19494");
		RtcChangeSet second = new RtcChangeSet("cs-2").setText("PL19494 edit 00570").setCreatorName("Gene")
				.setCreationDate(2000).addWorkItem(2512, "PL19494");
		RtcChangeSet merge = new RtcChangeSet("merge").setText("Merges").setCreatorName("Gene")
				.setCreationDate(3000).setLastChangeDate(3500).addWorkItem(2512, "PL19494").addWorkItem(7, "other");

		ChangeSetGroup group = new ChangeSetGroup(Arrays.asList(first, second, merge));

		assertEquals(Arrays.asList("cs-1", "cs-2", "merge"), group.getUuids());
		assertEquals("merge", group.getUuid());
		assertEquals("PL19494 edit 00570\nMerges", group.getComment());
		assertEquals("Gene", group.getCreatorName());
		assertEquals("gene@example.com", group.getEmailAddress());
		assertEquals(1000, group.getCreationDate());
		assertEquals(3500, group.getLastChangeDate());
		List<Long> numbers = new ArrayList<Long>();
		for (ChangeSet.WorkItem workItem : group.getWorkItems()) {
			numbers.add(workItem.getNumber());
		}
		assertEquals(Arrays.asList(2512L, 7L), numbers);
	}

	@Test
	public void testEmptyCommentsAreLeftOut() {
		ChangeSetGroup group = new ChangeSetGroup(Arrays.asList(new RtcChangeSet("a").setText(""),
				new RtcChangeSet("b").setText("Merges")));

		assertEquals("Merges", group.getComment());
	}

	@Test(expected = IllegalArgumentException.class)
	public void testNeedsMembers() {
		new ChangeSetGroup(new ArrayList<RtcChangeSet>());
	}
}
