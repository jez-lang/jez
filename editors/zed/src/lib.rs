//! Starts `jez lsp`, which is a part of the compiler, for Zed.

use zed_extension_api::{self as zed, settings::LspSettings, Command, LanguageServerId, Result, Worktree};

struct Jez;

impl zed::Extension for Jez {
    fn new() -> Self {
        Jez
    }

    fn language_server_command(&mut self, id: &LanguageServerId, worktree: &Worktree) -> Result<Command> {
        // The settings of Zed can name another program, as in `"lsp": {"jez": {"binary": {"path": "..."}}}`.
        let written = LspSettings::for_worktree(id.as_ref(), worktree).ok().and_then(|settings| settings.binary);
        let (path, arguments) = written.map_or((None, None), |binary| (binary.path, binary.arguments));
        let command = path
            .or_else(|| worktree.which("jez"))
            .ok_or("there is no 'jez' command. https://jez-lang.github.io/jez/start/first-program/ tells how to install it. If it isn't on the PATH, name it in the settings of Zed")?;
        Ok(Command { command, args: arguments.unwrap_or_else(|| vec!["lsp".into()]), env: worktree.shell_env() })
    }
}

zed::register_extension!(Jez);
