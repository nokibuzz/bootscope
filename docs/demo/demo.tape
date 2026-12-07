# Records docs/demo/bootscope.gif with https://github.com/charmbracelet/vhs
# Needs: faulty-shop running on localhost:8080 with traffic (docker compose up -d --build; demo/faulty-shop/traffic.sh &)
# and bootscope.jar built. Run from the repository root: vhs docs/demo/demo.tape

Output docs/demo/bootscope.gif
Set Shell "bash"
Set FontSize 15
Set Width 1280
Set Height 760
Set Padding 18
Set TypingSpeed 35ms
Set Theme "Catppuccin Mocha"

Hide
# user.home under /tmp keeps the dump paths in the output free of personal folder names.
Type `export PS1='$ '; bootscope() { java -Duser.home=/tmp/bootscope-demo -jar bootscope-cli/target/bootscope.jar --target http://localhost:8080/actuator "$@"; }` Enter
# Demo only: switch on the wrong-property fault and let traffic hit it.
Type "curl -s -X POST localhost:8080/faults/wrong-property > /dev/null; sleep 12; clear" Enter
Sleep 13s
Show

Type "# Customers report: checkout fails, but the payment provider says it is healthy." Enter
Sleep 1500ms
Type "# What an agent with curl would read: the raw Actuator answers" Enter
Type "for e in health env threaddump; do printf '%-11s %8s bytes\n' $e $(curl -s localhost:8080/actuator/$e | wc -c); done" Enter
Sleep 3s
Type "# What Bootscope returns: one triage call, ranked, secrets masked" Enter
Type "bootscope --call triage" Enter
Sleep 8s
Type "bootscope --call config_property shop.checkout.timeout-ms" Enter
Sleep 7s
Type "# Cause found in two calls: about 700 tokens, read from about 400 KB of Actuator output." Enter
Sleep 6s
