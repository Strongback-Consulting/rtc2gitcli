package to.rtc.cli.migrate.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.ibm.team.filesystem.cli.client.internal.changeset.ChangesetDiscardCmd;
import com.ibm.team.filesystem.cli.client.internal.changeset.ChangesetDiscardCmdOpts;
import com.ibm.team.filesystem.cli.core.AbstractSubcommand;
import com.ibm.team.filesystem.cli.core.subcommands.IScmClientConfiguration;
import com.ibm.team.filesystem.rcp.core.internal.changelog.IChangeLogOutput;
import com.ibm.team.rtc.cli.infrastructure.internal.parser.Options;
import com.ibm.team.rtc.cli.infrastructure.internal.parser.exceptions.ConflictingOptionException;

/**
 * <code>scm discard</code> of a change set from the target workspace; local files are restored as well.
 */
@SuppressWarnings("restriction")
public class DiscardCommandDelegate extends RtcCommandDelegate {

	public DiscardCommandDelegate(IScmClientConfiguration config, IChangeLogOutput output, RtcConnection connection,
			String workspace, List<String> changeSetUuids) {
		super(config, output, connection, "discard " + workspace + " " + String.join(" ", changeSetUuids),
				arguments(workspace, changeSetUuids));
	}

	private static List<String> arguments(String workspace, List<String> changeSetUuids) {
		List<String> args = new ArrayList<String>(Arrays.asList("-o", "-w", workspace));
		args.addAll(changeSetUuids);
		return args;
	}

	@Override
	AbstractSubcommand getCommand() {
		return new ChangesetDiscardCmd();
	}

	@Override
	Options getOptions() throws ConflictingOptionException {
		return new ChangesetDiscardCmdOpts().getOptions();
	}
}
