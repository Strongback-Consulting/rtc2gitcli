package to.rtc.cli.migrate.command;

import java.util.Collections;
import java.util.List;

import com.ibm.team.rtc.cli.infrastructure.internal.core.CLIClientException;

/**
 * The <code>scm</code> operations the migration performs on the target workspace. Each returns the <code>scm</code>
 * status code (see <code>com.ibm.team.filesystem.cli.core.Constants</code>).
 */
@SuppressWarnings("restriction")
public interface RtcCommands {

	/**
	 * @return the name of the target workspace the commands work on
	 */
	String getWorkspace();

	default int accept(String changeSetUuid, boolean acceptMissingChangeSets) throws CLIClientException {
		return accept(Collections.singletonList(changeSetUuid), acceptMissingChangeSets);
	}

	/**
	 * Accepts the change sets with one <code>scm accept</code>, the way a delivery of all of them would.
	 */
	int accept(List<String> changeSetUuids, boolean acceptMissingChangeSets) throws CLIClientException;

	/**
	 * @param component
	 *            component UUID or name, or <code>null</code> for the whole workspace
	 */
	int load(String component, boolean force) throws CLIClientException;

	/**
	 * Removes the change set from the target workspace and restores the sandbox files.
	 */
	default int discard(String changeSetUuid) throws CLIClientException {
		return discard(Collections.singletonList(changeSetUuid));
	}

	/**
	 * Removes the change sets from the target workspace with one <code>scm discard</code>.
	 */
	int discard(List<String> changeSetUuids) throws CLIClientException;
}
