# Running the tools on Windows

Every script in `tools/` has a PowerShell version next to it (`.ps1`). Both versions do the same thing: they take the same inputs, call `scm`, `git`, `uv`, `node` and `ant` with the same arguments, and write the same files.

| Shell script | PowerShell script |
|---|---|
| `tools/assemble-ee-scmtools.sh <repo> <dest> [platform]` | `tools\assemble-ee-scmtools.ps1 <repo> <dest> [-Platform <p>]` (default `win32.win32.x86_64` on Windows) |
| `tools/install-scmtools-plugin.sh <scmtools> [jar]` | `tools\install-scmtools-plugin.ps1 <scmtools> [jar]` |
| `tools/export-sysdefs -t -r -u -p -o` | `tools\export-sysdefs.ps1 -Toolkit -Repository -User -ProjectArea -Output` |
| `tools/migrate-zos -r -s -x -w -t [-m] [-c] [-f] [-S] [-T]` | `tools\migrate-zos.ps1 -Repository -Stream -Export -WorkDir -Target [-Properties] [-Schema] [-FoldMap] [-SourceWorkspace] [-TargetWorkspace]` |
| `tools/register-git-repo -k -r -u -p -n -g [-s] [-d] [-P] [-i] [-x]` | `tools\register-git-repo.ps1 -Toolkit -Repository -User -ProjectArea -Name -GitUrl [-HostingServer] [-Description] [-NoProcess] [-Insecure] [-PrintCommand]` |
| `tools/push-history [-n] <repo> <remote> [branch ...]` | `tools\push-history.ps1 <repo> <remote> [branch ...] [-CommitsPerPush n]` |

PowerShell parameter names ignore case, so `-s`/`-S` and `-t`/`-T` could not both exist. The PowerShell versions therefore use full names. Any unambiguous prefix works too (`-Repo`, `-Work`). `Get-Help tools\migrate-zos.ps1 -Detailed` shows the description of every parameter.

## What the VM needs

- **PowerShell:** Windows PowerShell 5.1, which every supported Windows version includes, or PowerShell 7. Nothing to install.
- **SCM Tools for Windows** (`scm.exe`), with Enterprise Extensions for z/OS migrations, and the migrate-to-git plugin installed. Build the plugin jar on any machine (`./mvnw verify`, or `mvnw.cmd verify` on Windows) and copy it over. Then install it with `install-scmtools-plugin.ps1`.
- **Other tools, on the PATH, as for the shell scripts:**
  - `git` (Git for Windows), for `migrate-zos` and `push-history`;
  - `uv`, for `migrate-zos`;
  - Apache Ant and a Java 17+, for `export-sysdefs`;
  - Node.js, for `register-git-repo`.
- **Python isn't needed:** `assemble-ee-scmtools.ps1` registers the EE bundles itself, where the shell version calls Python.

## Running them

Run the scripts from a PowerShell prompt:

```powershell
$env:SCM = 'D:\EWM\ee\scmtools\eclipse\scm.exe'      # when scm.exe is not on the PATH
& $env:SCM login -r https://ewm.example.com:9443/ccm -u jdoe -n ewm -c
.\tools\export-sysdefs.ps1 -Toolkit D:\EWM\buildtoolkit -Repository https://ewm.example.com:9443/ccm -User jdoe -ProjectArea "Payments" -Output sysdefs.xml
.\tools\migrate-zos.ps1 -Repository ewm -Stream "Payments Dev", "Payments Test=test" -Export sysdefs.xml -WorkDir D:\migration\work -Target D:\migration\app -Schema D:\zbuilder\schema.json
```

- **Several streams:** pass them as one comma-separated list, `-Stream "A", "B=test"`. Started from `cmd.exe` with `powershell -File`, a list arrives as separate words, and the script stops with "A positional parameter cannot be found". Start PowerShell first instead.
- **Execution policy:** Windows client editions block scripts by default. Which policy applies on a customer's VM is the customer's decision.
  - Where their rules allow it, `Set-ExecutionPolicy -Scope Process RemoteSigned` changes the policy for the current PowerShell window only.
  - A copy of this repository downloaded as a zip is marked as coming from the internet, which `RemoteSigned` blocks. `Get-ChildItem -Recurse tools | Unblock-File` removes the mark.
- **Errors:** a failure prints one `error: ...` line and exits with code 1, like the shell scripts.
- **Passwords:** `export-sysdefs.ps1` asks for the password and hands it to Ant in a properties file in your own temp folder, which it deletes afterwards. `register-git-repo.ps1` leaves the prompt to the Git Server Toolkit. Neither puts a password on a command line.
- **Elevation:** installing the plugin into an SCM Tools under `C:\Program Files` needs an elevated PowerShell. A copy elsewhere, for example made with `assemble-ee-scmtools.ps1`, does not.

## How they were tested

The PowerShell versions were run with PowerShell 7.7 on macOS against the shell versions on the same inputs. PSScriptAnalyzer checked them for Windows PowerShell 5.1 syntax, commands and .NET types. They have not yet been run on a Windows machine.

- **`push-history`:** the same refs and tags on the remote, a no-op rerun, explicit branches, a custom step size.
- **`install-scmtools-plugin` and `assemble-ee-scmtools`:** fake SCM Tools and Installation Manager repositories, covering a wrapped manifest header, `.source` bundles, the launcher, a bundle present as both jar and folder, non-bundle files, and CRLF in `bundles.info`. Both versions produced identical trees.
- **`export-sysdefs`:** a stand-in for Ant loads the properties file with Java's `Properties`. The password, a non-ASCII project area name and the output path came back unchanged.
- **`register-git-repo`:** a stand-in for the toolkit, run from a path with spaces. The same toolkit arguments as the shell version, and the Node.js preload is loaded. `NODE_OPTIONS` and the current folder are restored afterwards.
- **`migrate-zos`:** IBM's Mortgage sample, two streams, with a stand-in for `scm` and the already-migrated mirror. Both versions call `scm` with the same arguments, and the generated configuration is identical. The application repository has the same commit IDs from both versions.
