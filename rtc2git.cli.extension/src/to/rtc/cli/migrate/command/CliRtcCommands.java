package to.rtc.cli.migrate.command;

import java.util.List;

import com.ibm.team.filesystem.cli.core.subcommands.IScmClientConfiguration;
import com.ibm.team.filesystem.rcp.core.internal.changelog.IChangeLogOutput;
import com.ibm.team.rtc.cli.infrastructure.internal.core.CLIClientException;

/**
 * {@link RtcCommands} backed by in-process <code>scm accept</code> and <code>scm load</code>.
 */
@SuppressWarnings("restriction")
public class CliRtcCommands implements RtcCommands {
	private final IScmClientConfiguration config;
	private final IChangeLogOutput output;
	private final RtcConnection connection;
	private final String workspace;
	private final String sandboxDirectory;

	public CliRtcCommands(IScmClientConfiguration config, IChangeLogOutput output, RtcConnection connection,
			String workspace, String sandboxDirectory) {
		this.config = config;
		this.output = output;
		this.connection = connection;
		this.workspace = workspace;
		this.sandboxDirectory = sandboxDirectory;
	}

	@Override
	public String getWorkspace() {
		return workspace;
	}

	@Override
	public int accept(List<String> changeSetUuids, boolean acceptMissingChangeSets) throws CLIClientException {
		return new AcceptCommandDelegate(config, output, connection, workspace, changeSetUuids,
				acceptMissingChangeSets).run();
	}

	@Override
	public int discard(List<String> changeSetUuids) throws CLIClientException {
		return new DiscardCommandDelegate(config, output, connection, workspace, changeSetUuids).run();
	}

	@Override
	public int load(String component, boolean force) throws CLIClientException {
		return new LoadCommandDelegate(config, output, connection, workspace, component, force, sandboxDirectory)
				.run();
	}
}
