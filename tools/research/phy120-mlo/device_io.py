"""Explicit USB Root calls for the supervised research session."""
import shlex
import subprocess


def root(serial: str, command: str, timeout: int = 20):
    if not isinstance(serial, str) or not serial or any(char.isspace() for char in serial):
        raise ValueError("invalid device serial")
    try:
        return subprocess.run(
            ["adb", "-s", serial, "shell", "su -c " + shlex.quote(command)],
            capture_output=True, text=True, timeout=timeout,
        )
    except subprocess.TimeoutExpired:
        # TimeoutExpired embeds the command and partial output in its attributes.
        raise TimeoutError("device command timed out") from None


def checked(serial: str, command: str, timeout: int = 20) -> str:
    result = root(serial, command, timeout)
    if result.returncode:
        # Device stderr can contain kernel addresses or private configuration.
        raise RuntimeError(f"device command failed (exit {result.returncode})")
    return result.stdout
