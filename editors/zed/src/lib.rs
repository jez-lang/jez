//! Starts `jez lsp` and `jez debug --adapter`, which are parts of the compiler, for Zed.

use zed_extension_api::{
    self as zed,
    serde_json::{json, Value},
    settings::LspSettings,
    Command, DebugAdapterBinary, DebugConfig, DebugRequest, DebugScenario, DebugTaskDefinition, LanguageServerId, Result, StartDebuggingRequestArguments,
    StartDebuggingRequestArgumentsRequest, Worktree,
};

struct Jez;

const MISSING: &str = "there is no 'jez' command. https://jez-lang.github.io/jez/start/first-program/ tells how to install it. If it isn't on the PATH, name it in the settings of Zed";

impl zed::Extension for Jez {
    fn new() -> Self {
        Jez
    }

    fn language_server_command(&mut self, id: &LanguageServerId, worktree: &Worktree) -> Result<Command> {
        // The settings of Zed can name another program, as in `"lsp": {"jez": {"binary": {"path": "..."}}}`.
        let written = LspSettings::for_worktree(id.as_ref(), worktree).ok().and_then(|settings| settings.binary);
        let (path, arguments) = written.map_or((None, None), |binary| (binary.path, binary.arguments));
        let command = path.or_else(|| worktree.which("jez")).ok_or(MISSING)?;
        Ok(Command { command, args: arguments.unwrap_or_else(|| vec!["lsp".into()]), env: worktree.shell_env() })
    }

    fn get_dap_binary(&mut self, _adapter: String, config: DebugTaskDefinition, path: Option<String>, worktree: &Worktree) -> Result<DebugAdapterBinary, String> {
        let named = LspSettings::for_worktree("jez", worktree).ok().and_then(|settings| settings.binary).and_then(|binary| binary.path);
        let command = path.or(named).or_else(|| worktree.which("jez")).ok_or(MISSING)?;
        Ok(DebugAdapterBinary {
            command: Some(command),
            arguments: vec!["debug".into(), "--adapter".into()],
            envs: worktree.shell_env(),
            cwd: Some(worktree.root_path()),
            connection: None,
            request_args: StartDebuggingRequestArguments { configuration: config.config, request: StartDebuggingRequestArgumentsRequest::Launch },
        })
    }

    fn dap_request_kind(&mut self, _adapter: String, config: Value) -> Result<StartDebuggingRequestArgumentsRequest, String> {
        match config.get("request").and_then(Value::as_str) {
            None | Some("launch") => Ok(StartDebuggingRequestArgumentsRequest::Launch),
            Some(other) => Err(format!("jez only knows the request 'launch', not '{other}'")),
        }
    }

    /// From the window in which one chooses what to debug.
    fn dap_config_to_scenario(&mut self, config: DebugConfig) -> Result<DebugScenario, String> {
        let DebugRequest::Launch(launch) = config.request else {
            return Err("jez can only start a program, and not debug one that runs already".into());
        };
        let environment: Value = launch.envs.into_iter().map(|(name, value)| (name, Value::String(value))).collect::<zed::serde_json::Map<_, _>>().into();
        let mut wanted = json!({ "request": "launch", "program": launch.program, "args": launch.args, "env": environment, "stopOnEntry": config.stop_on_entry.unwrap_or(false) });
        if let Some(cwd) = launch.cwd {
            wanted["cwd"] = cwd.into();
        }
        Ok(DebugScenario { label: config.label, adapter: config.adapter, build: None, config: wanted.to_string(), tcp_connection: None })
    }
}

zed::register_extension!(Jez);
