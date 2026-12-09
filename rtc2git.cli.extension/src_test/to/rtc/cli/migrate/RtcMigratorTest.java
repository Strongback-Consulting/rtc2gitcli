package to.rtc.cli.migrate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import to.rtc.cli.migrate.command.RtcCommands;

import com.ibm.team.filesystem.cli.core.Constants;
import com.ibm.team.rtc.cli.infrastructure.internal.core.CLIClientException;

/**
 * How {@link RtcMigrator} reacts to the status codes of <code>scm accept</code> and <code>scm load</code>.
 */
@SuppressWarnings("restriction")
public class RtcMigratorTest {
	private static final int OK = Constants.STATUS_OK.intValue();

	private final ScriptedCommands commands = new ScriptedCommands();
	private final RecordingMigrator migrator = new RecordingMigrator();

	@Test
	public void testAcceptLoadsNewComponentOnceAndCommits() throws Throwable {
		commands.acceptResults(OK, OK);
		commands.loadResults(OK);

		migrator(false).migrateTag(tag("cs-1", "cs-2"));

		assertEquals(Arrays.asList("accept cs-1", "load comp-uuid", "accept cs-2"), commands.calls);
		assertEquals(Arrays.asList("cs-1", "cs-2"), migrator.commits);
		assertEquals(Arrays.asList("R1"), migrator.tags);
	}

	@Test
	public void testAlreadyLoadedComponentIsNotLoadedAgain() throws Throwable {
		commands.acceptResults(OK);

		migrator(false, "comp-uuid").migrateTag(tag("cs-1"));

		assertEquals(Arrays.asList("accept cs-1"), commands.calls);
	}

	@Test
	public void testAcceptFailureStopsWithoutCommit() throws Throwable {
		for (int status : new int[] { Constants.STATUS_CONFLICT, Constants.STATUS_NWAY_CONFLICT,
				Constants.STATUS_INTERNAL_ERROR }) {
			ScriptedCommands failing = new ScriptedCommands();
			failing.acceptResults(status);
			RecordingMigrator recording = new RecordingMigrator();
			try {
				new RtcMigrator(new StreamOutput(System.out), failing, recording, new File("."),
						Collections.singleton("comp-uuid"), false).migrateTag(tag("cs-1"));
				fail("status " + status + " must stop the migration");
			} catch (CLIClientException e) {
				assertTrue(e.getMessage(), e.getMessage().contains("[" + status + "]"));
			}
			assertTrue(recording.commits.isEmpty());
		}
	}

	@Test
	public void testOutOfSyncReloadsAndAcceptsAgain() throws Throwable {
		commands.acceptResults(Constants.STATUS_OUT_OF_SYNC, OK);
		commands.loadResults(OK);

		migrator(false, "comp-uuid").migrateTag(tag("cs-1"));

		assertEquals(Arrays.asList("accept cs-1", "load (all) --force", "accept cs-1"), commands.calls);
		assertEquals(Arrays.asList("cs-1"), migrator.commits);
	}

	@Test
	public void testOutOfSyncWithFailingReloadStops() throws Throwable {
		commands.acceptResults(Constants.STATUS_OUT_OF_SYNC);
		commands.loadResults(Constants.STATUS_FAILURE);

		try {
			migrator(false, "comp-uuid").migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage().contains("load --force"));
		}
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testFailedSandboxUpdateReloadsComponentAndAcceptsAgain() throws Throwable {
		commands.acceptResults(Constants.STATUS_FAILURE, Constants.STATUS_WORKSPACE_UNCHANGED);
		commands.loadResults(OK);

		migrator(false, "comp-uuid").migrateTag(tag("cs-1"));

		assertEquals(Arrays.asList("accept cs-1", "load comp-uuid --force", "accept cs-1"), commands.calls);
		assertEquals(Arrays.asList("cs-1"), migrator.commits);
	}

	@Test
	public void testFailureAfterReloadStopsWithoutCommit() throws Throwable {
		commands.acceptResults(Constants.STATUS_FAILURE, Constants.STATUS_FAILURE);
		commands.loadResults(OK);

		try {
			migrator(false, "comp-uuid").migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("[" + Constants.STATUS_FAILURE + "]"));
		}
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testFailedReloadAfterFailureStops() throws Throwable {
		commands.acceptResults(Constants.STATUS_FAILURE);
		commands.loadResults(Constants.STATUS_FAILURE);

		try {
			migrator(false, "comp-uuid").migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("load --force"));
		}
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testGapStopsByDefault() throws Throwable {
		commands.acceptResults(Constants.STATUS_GAP);

		try {
			migrator(false, "comp-uuid").migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage().contains("rtc.accept.missing.changesets"));
		}
		assertEquals(Arrays.asList("accept cs-1"), commands.calls);
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testGapAcceptsMissingChangeSetsWhenEnabled() throws Throwable {
		commands.acceptResults(Constants.STATUS_GAP, OK);

		migrator(true, "comp-uuid").migrateTag(tag("cs-1"));

		assertEquals(Arrays.asList("accept cs-1", "accept cs-1 --accept-missing-changesets"), commands.calls);
		assertEquals(Arrays.asList("cs-1"), migrator.commits);
	}

	@Test
	public void testUnchangedWorkspaceStillCommits() throws Throwable {
		commands.acceptResults(Constants.STATUS_WORKSPACE_UNCHANGED);

		migrator(false, "comp-uuid").migrateTag(tag("cs-1"));

		assertEquals(Arrays.asList("cs-1"), migrator.commits);
	}

	@Test
	public void testAlreadyMigratedChangeSetIsAcceptedButNotCommittedAgain() throws Throwable {
		commands.acceptResults(OK, OK);
		migrator.migrated.add("cs-1");

		migrator(false, "comp-uuid").migrateTag(tag("cs-1", "cs-2"));

		assertEquals(Arrays.asList("accept cs-1", "accept cs-2"), commands.calls);
		assertEquals(Arrays.asList("cs-2"), migrator.commits);
	}

	@Test
	public void testFailingComponentLoadStops() throws Throwable {
		commands.acceptResults(OK);
		commands.loadResults(Constants.STATUS_FAILURE);

		try {
			migrator(false).migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage().contains("Loading component"));
		}
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testFailureAfterAcceptExplainsHowToRecover() throws Throwable {
		commands.acceptResults(OK);
		commands.loadResults(Constants.STATUS_CFA_COLLISION);
		ByteArrayOutputStream log = new ByteArrayOutputStream();

		try {
			new RtcMigrator(new StreamOutput(new PrintStream(log, true)), commands, migrator, new File("."),
					Collections.<String> emptyList(), false).migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			// expected
		}
		assertTrue(log.toString(), log.toString().contains("scm discard -w \"target-ws\" cs-1"));
	}

	@Test
	public void testFailedAcceptNeedsNoRecovery() throws Throwable {
		commands.acceptResults(Constants.STATUS_FAILURE, Constants.STATUS_FAILURE);
		commands.loadResults(OK);
		ByteArrayOutputStream log = new ByteArrayOutputStream();

		try {
			new RtcMigrator(new StreamOutput(new PrintStream(log, true)), commands, migrator, new File("."),
					Collections.singleton("comp-uuid"), false).migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			// expected
		}
		assertFalse(log.toString().contains("scm discard"));
	}

	@Test
	public void testCommitFailureExplainsHowToRecover() throws Throwable {
		commands.acceptResults(OK);
		migrator.failCommit = true;
		ByteArrayOutputStream log = new ByteArrayOutputStream();

		try {
			new RtcMigrator(new StreamOutput(new PrintStream(log, true)), commands, migrator, new File("."),
					Collections.singleton("comp-uuid"), false).migrateTag(tag("cs-1"));
			fail();
		} catch (IllegalStateException e) {
			// expected
		}
		assertTrue(log.toString().contains("scm discard -w \"target-ws\" cs-1"));
	}

	@Test
	public void testFilePropertiesAreReadAfterEachAccept() throws Throwable {
		commands.acceptResults(OK, OK);
		final List<String> read = new ArrayList<String>();
		RtcMigrator rtcMigrator = migrator(false, "comp-uuid");
		rtcMigrator.useChangeSetDetails(new ChangeSetDetails() {
			@Override
			public java.util.Collection<FileProperties> readAll() {
				return Collections.emptyList();
			}

			@Override
			public Update read(String changeSetUuid) {
				read.add(changeSetUuid);
				return new Update(99000).changed(FileProperties.file("item-" + changeSetUuid,
						changeSetUuid + ".txt", FileProperties.LineDelimiter.LF, "text/plain", "UTF-8", false,
						Collections.<String, String> emptyMap()));
			}
		}, Collections.<FileProperties> emptyList());

		rtcMigrator.migrateTag(tag("cs-1", "cs-2"));

		assertEquals(Arrays.asList("cs-1", "cs-2"), read);
		assertEquals(Arrays.asList(1, 2), migrator.propertyUpdates);
		assertEquals(Arrays.asList(99000L, 99000L), migrator.lastChangeDates);
	}

	@Test
	public void testConflictStopsByDefaultAndExplainsHowToRecover() throws Throwable {
		commands.acceptResults(Constants.STATUS_CONFLICT);
		ByteArrayOutputStream log = new ByteArrayOutputStream();

		try {
			new RtcMigrator(new StreamOutput(new PrintStream(log, true)), commands, migrator, new File("."),
					Collections.singleton("comp-uuid"), false).migrateTag(tag("cs-1", "cs-2"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("[11]"));
		}
		assertEquals(Arrays.asList("accept cs-1"), commands.calls);
		assertTrue(migrator.commits.isEmpty());
		// scm leaves a conflicting change set accepted
		assertTrue(log.toString(), log.toString().contains("scm discard -w \"target-ws\" cs-1"));
	}

	@Test
	public void testConflictIsAcceptedTogetherWithFollowingChangeSetsUntilClean() throws Throwable {
		int conflict = Constants.STATUS_CONFLICT;
		// cs-0; cs-1 alone; 2 together; 4 together (clean); 3 together (clean)
		commands.acceptResults(OK, conflict, conflict, OK, OK, OK);
		RtcMigrator rtcMigrator = migrator(false, "comp-uuid");
		rtcMigrator.setConflictGroupLimit(50);

		rtcMigrator.migrateTag(tag("cs-0", "cs-1", "cs-2", "merge", "cs-4"));

		assertEquals(Arrays.asList("accept cs-0", "accept cs-1", "discard cs-1", "accept cs-1 cs-2",
				"discard cs-1 cs-2", "accept cs-1 cs-2 merge cs-4", "discard cs-1 cs-2 merge cs-4",
				"accept cs-1 cs-2 merge", "accept cs-4"), commands.calls);
		assertEquals(Arrays.asList("cs-0", "cs-1+cs-2+merge", "cs-4"), migrator.commits);
		assertEquals(Arrays.asList("R1"), migrator.tags);
	}

	@Test
	public void testConflictGroupHalvesTheStepWhenScmRefusesTooManyConflicts() throws Throwable {
		// 1..9 conflict, 10..12 are clean, from 13 on scm refuses (n-way, accepts nothing)
		final List<String> calls = new ArrayList<String>();
		RtcCommands nWay = new RtcCommands() {
			@Override
			public String getWorkspace() {
				return "target-ws";
			}

			@Override
			public int accept(List<String> changeSetUuids, boolean acceptMissingChangeSets) {
				int size = changeSetUuids.size();
				if (!changeSetUuids.get(0).equals("cs-1")) {
					return OK;
				}
				calls.add("a" + size);
				return size > 12 ? Constants.STATUS_NWAY_CONFLICT : size >= 10 ? OK : Constants.STATUS_CONFLICT;
			}

			@Override
			public int discard(List<String> changeSetUuids) {
				calls.add("d" + changeSetUuids.size());
				return OK;
			}

			@Override
			public int load(String component, boolean force) {
				return OK;
			}
		};
		RtcMigrator rtcMigrator = new RtcMigrator(new StreamOutput(System.out), nWay, migrator, new File("."),
				Collections.singleton("comp-uuid"), false);
		rtcMigrator.setConflictGroupLimit(500);
		String[] uuids = new String[20];
		for (int i = 0; i < uuids.length; i++) {
			uuids[i] = "cs-" + (i + 1);
		}

		rtcMigrator.migrateTag(tag(uuids));

		// nothing is discarded after the refused 16: scm did not accept them
		assertEquals(Arrays.asList("a1", "d1", "a2", "d2", "a4", "d4", "a8", "d8", "a16", "a12", "d12", "a10", "d10",
				"a9", "d9", "a10"), calls);
		assertEquals("cs-1+cs-2+cs-3+cs-4+cs-5+cs-6+cs-7+cs-8+cs-9+cs-10", migrator.commits.get(0));
		assertEquals(11, migrator.commits.size());
	}

	@Test
	public void testConflictGroupGrowsByDoublingAndIsNarrowedToTheShortestCleanRun() throws Throwable {
		final int mergeAt = 6; // cs-1 .. cs-6 together are the first clean run
		final List<Integer> sizes = new ArrayList<Integer>();
		RtcCommands bySize = new RtcCommands() {
			@Override
			public String getWorkspace() {
				return "target-ws";
			}

			@Override
			public int accept(List<String> changeSetUuids, boolean acceptMissingChangeSets) {
				int size = changeSetUuids.size();
				if (!changeSetUuids.get(0).equals("cs-1")) {
					return OK;
				}
				sizes.add(size);
				return size >= mergeAt ? OK : Constants.STATUS_CONFLICT;
			}

			@Override
			public int discard(List<String> changeSetUuids) {
				return OK;
			}

			@Override
			public int load(String component, boolean force) {
				return OK;
			}
		};
		RtcMigrator rtcMigrator = new RtcMigrator(new StreamOutput(System.out), bySize, migrator, new File("."),
				Collections.singleton("comp-uuid"), false);
		rtcMigrator.setConflictGroupLimit(500);
		String[] uuids = new String[20];
		for (int i = 0; i < uuids.length; i++) {
			uuids[i] = "cs-" + (i + 1);
		}

		rtcMigrator.migrateTag(tag(uuids));

		// 1, 2, 4 conflict; 8 is clean; bisection: 6 clean, 5 conflicts; then 6 again
		assertEquals(Arrays.asList(1, 2, 4, 8, 6, 5, 6), sizes);
		assertEquals("cs-1+cs-2+cs-3+cs-4+cs-5+cs-6", migrator.commits.get(0));
		assertEquals(Arrays.asList("cs-7", "cs-20"),
				Arrays.asList(migrator.commits.get(1), migrator.commits.get(migrator.commits.size() - 1)));
		assertEquals(15, migrator.commits.size());
	}

	@Test
	public void testConflictGroupTakesOnlyChangeSetsOfTheSameComponent() throws Throwable {
		int conflict = Constants.STATUS_CONFLICT;
		commands.acceptResults(conflict, OK, OK);
		RtcTag tag = new RtcTag("bl-1").setOriginalName("R1").setCreationDate(1000);
		tag.add(changeSet("cs-1", "comp-uuid", 1));
		tag.add(changeSet("other", "other-uuid", 2));
		tag.add(changeSet("merge", "comp-uuid", 3));
		RtcMigrator rtcMigrator = migrator(false, "comp-uuid", "other-uuid");
		rtcMigrator.setConflictGroupLimit(50);

		rtcMigrator.migrateTag(tag);

		assertEquals(Arrays.asList("accept cs-1", "discard cs-1", "accept cs-1 merge", "accept other"),
				commands.calls);
		assertEquals(Arrays.asList("cs-1+merge", "other"), migrator.commits);
	}

	@Test
	public void testConflictGroupStopsAtTheLimit() throws Throwable {
		int conflict = Constants.STATUS_CONFLICT;
		commands.acceptResults(conflict, conflict);
		ByteArrayOutputStream log = new ByteArrayOutputStream();
		RtcMigrator rtcMigrator = new RtcMigrator(new StreamOutput(new PrintStream(log, true)), commands, migrator,
				new File("."), Collections.singleton("comp-uuid"), false);
		rtcMigrator.setConflictGroupLimit(2);

		try {
			rtcMigrator.migrateTag(tag("cs-1", "cs-2", "cs-3"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("did not resolve the conflict"));
		}
		assertEquals(Arrays.asList("accept cs-1", "discard cs-1", "accept cs-1 cs-2", "discard cs-1 cs-2"),
				commands.calls);
		assertTrue(migrator.commits.isEmpty());
		assertFalse(log.toString().contains("scm discard"));
	}

	@Test
	public void testConflictGroupStopsWhenTheTagHasNoMoreChangeSets() throws Throwable {
		commands.acceptResults(Constants.STATUS_CONFLICT);
		RtcMigrator rtcMigrator = migrator(false, "comp-uuid");
		rtcMigrator.setConflictGroupLimit(50);

		try {
			rtcMigrator.migrateTag(tag("cs-1"));
			fail();
		} catch (CLIClientException e) {
			assertTrue(e.getMessage(), e.getMessage().contains("no more change sets"));
		}
		assertEquals(Arrays.asList("accept cs-1", "discard cs-1"), commands.calls);
		assertTrue(migrator.commits.isEmpty());
	}

	@Test
	public void testConflictGroupReadsPropertiesOfEveryMember() throws Throwable {
		commands.acceptResults(Constants.STATUS_CONFLICT, OK);
		final List<String> read = new ArrayList<String>();
		RtcMigrator rtcMigrator = migrator(false, "comp-uuid");
		rtcMigrator.setConflictGroupLimit(50);
		rtcMigrator.useChangeSetDetails(new ChangeSetDetails() {
			@Override
			public java.util.Collection<FileProperties> readAll() {
				return Collections.emptyList();
			}

			@Override
			public Update read(String changeSetUuid) {
				read.add(changeSetUuid);
				return new Update(changeSetUuid.equals("merge") ? 77000 : 66000);
			}
		}, Collections.<FileProperties> emptyList());

		rtcMigrator.migrateTag(tag("cs-1", "merge"));

		assertEquals(Arrays.asList("cs-1", "merge"), read);
		// one update of the generated files for the single commit
		assertEquals(1, migrator.propertyUpdates.size());
		// the commit date is the completion of the merge
		assertEquals(Arrays.asList(77000L), migrator.lastChangeDates);
	}

	private static RtcChangeSet changeSet(String uuid, String componentUuid, long date) {
		return new RtcChangeSet(uuid).setComponent(componentUuid).setComponentUuid(componentUuid)
				.setCreationDate(date).setText("comment " + uuid);
	}

	private RtcMigrator migrator(boolean acceptMissing, String... loadedComponents) {
		return new RtcMigrator(new StreamOutput(System.out), commands, migrator, new File("."),
				Arrays.asList(loadedComponents), acceptMissing);
	}

	private static RtcTag tag(String... changeSetUuids) {
		RtcTag tag = new RtcTag("bl-1").setOriginalName("R1").setCreationDate(1000);
		long date = 1;
		for (String uuid : changeSetUuids) {
			tag.add(new RtcChangeSet(uuid).setComponent("comp").setComponentUuid("comp-uuid")
					.setCreationDate(date++).setText("comment " + uuid));
		}
		return tag;
	}

	private static final class ScriptedCommands implements RtcCommands {
		final List<String> calls = new ArrayList<String>();
		private final Deque<Integer> acceptResults = new ArrayDeque<Integer>();
		private final Deque<Integer> loadResults = new ArrayDeque<Integer>();

		void acceptResults(int... results) {
			for (int result : results) {
				acceptResults.add(result);
			}
		}

		void loadResults(int... results) {
			for (int result : results) {
				loadResults.add(result);
			}
		}

		@Override
		public String getWorkspace() {
			return "target-ws";
		}

		@Override
		public int accept(List<String> changeSetUuids, boolean acceptMissingChangeSets) {
			calls.add("accept " + String.join(" ", changeSetUuids)
					+ (acceptMissingChangeSets ? " --accept-missing-changesets" : ""));
			return acceptResults.remove();
		}

		@Override
		public int discard(List<String> changeSetUuids) {
			calls.add("discard " + String.join(" ", changeSetUuids));
			return OK;
		}

		@Override
		public int load(String component, boolean force) {
			calls.add("load " + (component == null ? "(all)" : component) + (force ? " --force" : ""));
			return loadResults.remove();
		}
	}

	private static final class RecordingMigrator implements Migrator {
		final List<String> commits = new ArrayList<String>();
		final List<String> tags = new ArrayList<String>();
		final Set<String> migrated = new HashSet<String>();
		boolean failCommit;
		final List<Integer> propertyUpdates = new ArrayList<Integer>();
		final List<Long> lastChangeDates = new ArrayList<Long>();

		@Override
		public void updateFileProperties(java.util.Collection<FileProperties> files) {
			propertyUpdates.add(files.size());
		}

		@Override
		public void init(File sandboxRootDirectory) {
		}

		@Override
		public void close() {
		}

		@Override
		public void createTag(Tag tag) {
			tags.add(tag.getName());
		}

		@Override
		public void commitChanges(ChangeSet changeSet) {
			if (failCommit) {
				throw new IllegalStateException("disk full");
			}
			commits.add(String.join("+", changeSet.getUuids()));
			lastChangeDates.add(changeSet.getLastChangeDate());
		}

		@Override
		public void intermediateCleanup() {
		}

		@Override
		public boolean needsIntermediateCleanup() {
			return false;
		}

		@Override
		public boolean isMigrated(String changeSetUuid) {
			return migrated.contains(changeSetUuid);
		}
	}
}
