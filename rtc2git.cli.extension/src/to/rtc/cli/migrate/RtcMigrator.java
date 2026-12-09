package to.rtc.cli.migrate;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import to.rtc.cli.migrate.command.RtcCommands;
import to.rtc.cli.migrate.util.Files;

import com.ibm.team.filesystem.cli.core.Constants;
import com.ibm.team.filesystem.rcp.core.internal.changelog.IChangeLogOutput;
import com.ibm.team.rtc.cli.infrastructure.internal.core.CLIClientException;

/**
 * Replays change sets into the sandbox (accept, load) and hands each one to the {@link Migrator} for committing.
 */
@SuppressWarnings("restriction")
public class RtcMigrator {

	private static final int ACCEPTS_BEFORE_LOCAL_HISTORY_CLEAN = 1000;
	/** default for {@link #setConflictGroupLimit(int)} */
	public static final int DEFAULT_CONFLICT_GROUP_LIMIT = 500;
	protected final IChangeLogOutput output;
	private final RtcCommands commands;
	private final Migrator migrator;
	private final Set<String> initiallyLoadedComponents;
	private final boolean acceptMissingChangeSets;
	private int conflictGroupLimit;
	private ChangeSetDetails details;
	private final FilePropertiesModel model = new FilePropertiesModel();
	private MigrationReport report;
	private File sandboxDirectory;
	/** change sets that are in the target workspace but not committed yet */
	private final List<String> pending = new ArrayList<String>();

	/**
	 * @param initiallyLoadedComponents
	 *            UUIDs of the components already loaded in the sandbox
	 * @param acceptMissingChangeSets
	 *            on a gap, accept the missing change sets together with the requested one (they end up in a single
	 *            commit); otherwise a gap stops the migration
	 */
	public RtcMigrator(IChangeLogOutput output, RtcCommands commands, Migrator migrator, File sandboxDirectory,
			Collection<String> initiallyLoadedComponents, boolean acceptMissingChangeSets) {
		this.output = output;
		this.commands = commands;
		this.migrator = migrator;
		this.sandboxDirectory = sandboxDirectory;
		this.initiallyLoadedComponents = new HashSet<String>(initiallyLoadedComponents);
		this.acceptMissingChangeSets = acceptMissingChangeSets;
	}

	/**
	 * What to do when accepting a change set conflicts. That happens when it was made on another stream in parallel
	 * to change sets that are accepted already, and a later change set merged both lines: the stream received them
	 * together, so there was no conflict there.
	 *
	 * @param limit
	 *            0 (default): a conflict stops the migration. Otherwise the conflicting change set is discarded and
	 *            accepted again together with the following change sets of its component: the shortest such run that
	 *            accepts without conflicts, of at most this many change sets. They become one commit.
	 */
	public void setConflictGroupLimit(int limit) {
		this.conflictGroupLimit = limit;
	}

	/**
	 * Reads the EWM file properties after each accept and passes them to the migrator.
	 *
	 * @param initial
	 *            the properties of the files already in the sandbox
	 */
	public void useChangeSetDetails(ChangeSetDetails changeSetDetails, Collection<FileProperties> initial) {
		this.details = changeSetDetails;
		model.reset(initial);
	}

	public void setReport(MigrationReport report) {
		this.report = report;
	}

	public void migrateTag(RtcTag tag) throws CLIClientException {
		List<RtcChangeSet> changeSets = tag.getOrderedChangeSets();
		int changeSetCounter = 0;
		int numberOfChangesets = changeSets.size();
		String tagName = tag.getName();
		// change sets that were accepted as part of a group ahead of their position
		Set<RtcChangeSet> done = Collections.newSetFromMap(new java.util.IdentityHashMap<RtcChangeSet, Boolean>());
		for (int index = 0; index < changeSets.size(); index++) {
			RtcChangeSet changeSet = changeSets.get(index);
			if (done.contains(changeSet)) {
				continue;
			}
			try {
				long startAccept = System.currentTimeMillis();
				List<RtcChangeSet> group = acceptAndLoadChangeSet(changeSets, index);
				done.addAll(group);
				handleInitialLoad(changeSet);
				if (details != null) {
					for (RtcChangeSet member : group) {
						ChangeSetDetails.Update update = details.read(member.getUuid());
						member.setLastChangeDate(update.getLastChangeDate());
						model.apply(update);
					}
					migrator.updateFileProperties(model.getAll());
				}
				long acceptDuration = System.currentTimeMillis() - startAccept;
				long commitDuration = 0;
				if (group.size() == 1 && migrator.isMigrated(changeSet.getUuid())) {
					output.writeLine("Change set [" + changeSet.getUuid() + "] was already migrated, no new commit");
					if (report != null) {
						report.changeSetSkipped(changeSet, changeSet.getComponent(), tagName);
					}
				} else {
					if (group.size() > 1 && migrator.isMigrated(changeSet.getUuid())) {
						throw new IllegalStateException("Change set [" + changeSet.getUuid()
								+ "] was migrated by an earlier run, but now conflicts and must be committed together"
								+ " with later change sets. Migrate into a new repository.");
					}
					ChangeSet commit = group.size() == 1 ? changeSet : new ChangeSetGroup(group);
					commitDuration = commit(commit);
					if (report != null) {
						for (RtcChangeSet member : group) {
							report.changeSetMigrated(member, member.getComponent(), tagName,
									migrator.getLastCommitId());
						}
					}
				}
				pending.clear();
				changeSetCounter += group.size();
				output.writeLine("Migrated [" + tagName + "] [" + changeSetCounter + "]/[" + numberOfChangesets
						+ "] changesets. Accept took " + acceptDuration + "ms commit took " + commitDuration + "ms");
				if (migrator.needsIntermediateCleanup()) {
					intermediateCleanup();
				}
				if (changeSetCounter % ACCEPTS_BEFORE_LOCAL_HISTORY_CLEAN < group.size()) {
					cleanLocalHistory();
				}
			} catch (CLIClientException | RuntimeException failure) {
				output.writeLine("Changeset details:");
				output.writeLine("  Tag original name       : " + tag.getOriginalName());
				output.writeLine("  Tag creation date       : " + new Date(tag.getCreationDate()));
				output.writeLine("  Changeset comment       : " + changeSet.getComment());
				output.writeLine("  Changeset creator       : " + changeSet.getCreatorName());
				output.writeLine("  Changeset creation date : " + new Date(changeSet.getCreationDate()));
				output.writeLine("  Changeset component     : " + changeSet.getComponent());
				output.writeLine("  Changeset UUID          : " + changeSet.getUuid());
				if (!pending.isEmpty()) {
					// a rerun would not see them as incoming any more and they would be missing in git
					output.writeLine("Change set(s) " + pending + " are accepted in workspace ["
							+ commands.getWorkspace() + "] but not committed. Before running the migration again,"
							+ " discard them with:");
					output.writeLine("  scm discard -w \"" + commands.getWorkspace() + "\" " + String.join(" ", pending)
							+ "   (plus your -r/login options)");
				}
				throw failure;
			}
		}
		cleanLocalHistory();
		if (tag.doCreateTag()) {
			migrator.createTag(tag);
			if (report != null) {
				report.tagged(tag);
			}
		}
	}

	void intermediateCleanup() {
		long startCleanup = System.currentTimeMillis();
		migrator.intermediateCleanup();
		output.writeLine("Intermediate cleanup had ["
				+ (TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - startCleanup)) + "]sec");
	}

	long commit(ChangeSet changeSet) {
		long startCommit = System.currentTimeMillis();
		migrator.commitChanges(changeSet);
		return System.currentTimeMillis() - startCommit;
	}

	private void cleanLocalHistory() {
		File localHistoryDirectory = new File(sandboxDirectory,
				".metadata/.plugins/org.eclipse.core.resources/.history");
		if (localHistoryDirectory.exists() && localHistoryDirectory.isDirectory()) {
			long start = System.currentTimeMillis();
			Files.delete(localHistoryDirectory);
			output.writeLine("Cleanup of local history had ["
					+ (TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - start)) + "]sec");
		}
	}

	/**
	 * Accepts the change set at the index, together with following change sets of its component when it conflicts
	 * on its own (see {@link #setConflictGroupLimit(int)}).
	 *
	 * @return the accepted change sets, in delivery order: the one at the index first
	 */
	private List<RtcChangeSet> acceptAndLoadChangeSet(List<RtcChangeSet> changeSets, int index)
			throws CLIClientException {
		output.setIndent(2);
		RtcChangeSet changeSet = changeSets.get(index);
		List<RtcChangeSet> group = Collections.singletonList(changeSet);
		int result = accept(group);
		if (isConflict(result) && conflictGroupLimit > 1) {
			group = acceptConflictGroup(changeSets, index, result == Constants.STATUS_CONFLICT ? 1 : 0);
			result = Constants.STATUS_OK.intValue();
			output.writeLine("WARNING: change set [" + changeSet.getUuid() + "] conflicts on its own; " + group.size()
					+ " change sets " + uuids(group) + " are committed as a single commit");
		}
		if (!isSuccess(result)) {
			requireSuccess("accept " + String.join(" ", uuids(group)), result);
		}
		return group;
	}

	/**
	 * Finds the shortest run of the conflicting change set and the following change sets of its component that
	 * accepts cleanly, and leaves it accepted. The merge that resolves a conflict can come many change sets later
	 * (a whole project delivery in between), so the run grows in doubling steps and is then narrowed by bisection:
	 * about 2·log2(n) accepts instead of n. When scm refuses a run because it would bring too many conflicts (status
	 * 21, nothing is accepted then), the step is halved instead.
	 *
	 * @param accepted
	 *            how many of the change sets are in the workspace: 1 after a conflict, 0 after scm refused the accept
	 * @return the accepted change sets, in delivery order
	 */
	private List<RtcChangeSet> acceptConflictGroup(List<RtcChangeSet> changeSets, int index, int accepted)
			throws CLIClientException {
		RtcChangeSet changeSet = changeSets.get(index);
		List<RtcChangeSet> candidates = new ArrayList<RtcChangeSet>();
		for (int i = index; i < changeSets.size() && candidates.size() < conflictGroupLimit; i++) {
			if (changeSet.getComponentKey().equals(changeSets.get(i).getComponentKey())) {
				candidates.add(changeSets.get(i));
			}
		}
		acceptedRun = accepted;
		int conflicting = 1; // longest run known not to be clean
		int clean = 0; // shortest run known to be clean, 0 while none is
		int step = 1;
		while (clean == 0) {
			if (conflicting == candidates.size()) {
				discardConflicting(candidates.subList(0, acceptedRun));
				throw new CLIClientException("Change set [" + changeSet.getUuid() + "] conflicts, and accepting it"
						+ " together with the following " + (candidates.size() - 1) + " change set(s) of component ["
						+ changeSet.getComponent() + "] did not resolve the conflict"
						+ (candidates.size() < conflictGroupLimit ? " (no more change sets in this tag)" : "")
						+ ". The change sets were discarded again.");
			}
			int size = Math.min(conflicting + step, candidates.size());
			int run = tryRun(candidates, size);
			if (run == RUN_CLEAN) {
				clean = size;
			} else if (run == RUN_CONFLICT || size == conflicting + 1) {
				conflicting = size;
				step *= 2;
			} else {
				step = Math.max(1, (size - conflicting) / 2);
			}
		}
		while (clean - conflicting > 1) {
			int size = (conflicting + clean) / 2;
			if (tryRun(candidates, size) == RUN_CLEAN) {
				clean = size;
			} else {
				conflicting = size;
			}
		}
		if (acceptedRun != clean && tryRun(candidates, clean) != RUN_CLEAN) {
			throw new CLIClientException("Change sets " + uuids(candidates.subList(0, clean))
					+ " were accepted without conflicts before, but conflict now");
		}
		return new ArrayList<RtcChangeSet>(candidates.subList(0, clean));
	}

	private static final int RUN_CLEAN = 0;
	private static final int RUN_CONFLICT = 1;
	private static final int RUN_REFUSED = 2;
	/** how many of the conflict candidates are in the workspace */
	private int acceptedRun;

	/**
	 * Replaces the candidates in the workspace by the first <code>size</code> ones.
	 *
	 * @return {@link #RUN_CLEAN}; {@link #RUN_CONFLICT} (they stay accepted); or {@link #RUN_REFUSED} (too many
	 *         conflicts, scm accepted nothing)
	 */
	private int tryRun(List<RtcChangeSet> candidates, int size) throws CLIClientException {
		if (acceptedRun > 0) {
			discardConflicting(candidates.subList(0, acceptedRun));
			acceptedRun = 0;
		}
		List<RtcChangeSet> run = candidates.subList(0, size);
		output.writeLine("Conflict: accepting " + size + " change sets together: " + uuids(run));
		int result = accept(run);
		if (result == Constants.STATUS_NWAY_CONFLICT) {
			return RUN_REFUSED;
		}
		acceptedRun = size;
		if (result == Constants.STATUS_CONFLICT) {
			return RUN_CONFLICT;
		}
		requireSuccess("accept " + String.join(" ", uuids(run)), isSuccess(result) ? Constants.STATUS_OK : result);
		return RUN_CLEAN;
	}

	/**
	 * One <code>scm accept</code> of the change sets, handling out-of-sync sandboxes and gaps.
	 */
	private int accept(List<RtcChangeSet> group) throws CLIClientException {
		List<String> uuids = uuids(group);
		int result = commands.accept(uuids, false);
		if (result == Constants.STATUS_OUT_OF_SYNC) {
			output.writeLine("Sandbox out of sync, loading the workspace again with --force");
			requireSuccess("load --force", commands.load(null, true));
			result = commands.accept(uuids, false);
		}
		if (result == Constants.STATUS_FAILURE) {
			// typically the workspace took the change sets but scm could not update the sandbox ("Unable to modify
			// <file> because its not a file. Reload component ..."), for example after a case-only rename on a
			// case-insensitive file system; the accept again then finds the workspace unchanged
			RtcChangeSet first = group.get(0);
			output.writeLine("WARNING: accept of " + uuids + " failed with status [" + result
					+ "]; loading component [" + first.getComponent() + "] again with --force and accepting again");
			requireSuccess("load --force " + first.getComponent(), commands.load(first.getComponentKey(), true));
			result = commands.accept(uuids, false);
		}
		if (result == Constants.STATUS_GAP) {
			if (!acceptMissingChangeSets) {
				throw new CLIClientException("Accepting change set(s) " + uuids
						+ " requires earlier change sets that are not accepted yet (gap). Set"
						+ " rtc.accept.missing.changesets=true to accept them together with this change set;"
						+ " they are then committed as a single commit.");
			}
			output.writeLine("WARNING: gap in change set(s) " + uuids
					+ "; accepting the missing change sets into the same commit");
			result = commands.accept(uuids, true);
		}
		// scm leaves conflicting change sets accepted in the workspace; with too many conflicts (n-way) it accepts
		// nothing
		pending.clear();
		if (isSuccess(result) || result == Constants.STATUS_CONFLICT) {
			pending.addAll(uuids);
		}
		return result;
	}

	private void discardConflicting(List<RtcChangeSet> group) throws CLIClientException {
		List<String> uuids = uuids(group);
		requireSuccess("discard " + String.join(" ", uuids), commands.discard(uuids));
		pending.clear();
	}

	private static boolean isConflict(int result) {
		return result == Constants.STATUS_CONFLICT || result == Constants.STATUS_NWAY_CONFLICT;
	}

	private static boolean isSuccess(int result) {
		return result == Constants.STATUS_OK.intValue() || result == Constants.STATUS_WORKSPACE_UNCHANGED;
	}

	private static List<String> uuids(List<RtcChangeSet> group) {
		List<String> uuids = new ArrayList<String>();
		for (RtcChangeSet member : group) {
			uuids.add(member.getUuid());
		}
		return uuids;
	}

	private void handleInitialLoad(RtcChangeSet changeSet) throws CLIClientException {
		String component = changeSet.getComponentKey();
		if (!initiallyLoadedComponents.contains(component)) {
			int result = commands.load(component, false);
			if (result != Constants.STATUS_OK.intValue()) {
				throw new CLIClientException("Loading component [" + changeSet.getComponent()
						+ "] failed with status [" + result + "]. Is the sandbox valid? Run [scm load] of the target"
						+ " workspace before [scm migrate-to-git].");
			}
			initiallyLoadedComponents.add(component);
		}
	}

	private static void requireSuccess(String operation, int result) throws CLIClientException {
		if (result != Constants.STATUS_OK.intValue()) {
			throw new CLIClientException("[" + operation + "] failed with status [" + result + "]");
		}
	}
}
