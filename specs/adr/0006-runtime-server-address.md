# ADR 0006: Server address chosen at run time

Status: accepted. Waha Platform's rule, adapted to a web app: a saved address beats the file, which beats the build setting.
The address is tested against `/api/health` before it is saved; a failed test changes nothing. The saved address and the
signed-in session are per browser. Because a dashboard can now talk to any server, the server's CORS list is the control
that decides which dashboards it accepts.
