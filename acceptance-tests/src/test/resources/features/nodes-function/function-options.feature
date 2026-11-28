@acceptance @spec:nodes-function
Feature: Function node options: switch rules, change rules, range, trigger, delay, template, filter

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario Outline: Switch rule types decide the output
    # host in 'in' -> switch (payload: <rule>, else) -> host out 'match' / host out 'other'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sw"]]},
        {"id": "sw", "type": "switch", "property": "payload", "propertyType": "msg",
         "rules": [<rule>, {"t": "else"}], "checkall": "false", "repair": false, "outputs": 2,
         "wires": [["match"], ["other"]]},
        {"id": "match", "type": "host out", "channel": "match", "wires": []},
        {"id": "other", "type": "host out", "channel": "other", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": <payload>} on channel "in"
    Then channel "<channel>" receives a message with payload <payload>
    And channel "<not>" receives nothing

    Examples:
      | rule                                                          | payload       | channel | not   |
      | {"t": "neq", "v": "a", "vt": "str"}                           | "b"           | match   | other |
      | {"t": "lt", "v": "10", "vt": "num"}                           | "9"           | match   | other |
      | {"t": "lte", "v": "10", "vt": "num"}                          | 11            | other   | match |
      | {"t": "gt", "v": "10", "vt": "num"}                           | "11"          | match   | other |
      | {"t": "gte", "v": "b", "vt": "str"}                           | "a"           | other   | match |
      | {"t": "btwn", "v": "1", "vt": "num", "v2": "5", "v2t": "num"} | 3             | match   | other |
      | {"t": "btwn", "v": "5", "vt": "num", "v2": "1", "v2t": "num"} | 3             | match   | other |
      | {"t": "cont", "v": "ell", "vt": "str"}                        | "hello"       | match   | other |
      | {"t": "regex", "v": "^H.L", "vt": "str", "case": true}        | "hello"       | match   | other |
      | {"t": "regex", "v": "^H.L", "vt": "str", "case": false}       | "hello"       | other   | match |
      | {"t": "regex", "v": "(?<=a)b", "vt": "str", "case": false}    | "ab"          | match   | other |
      | {"t": "true"}                                                 | true          | match   | other |
      | {"t": "false"}                                                | 0             | other   | match |
      | {"t": "null"}                                                 | null          | match   | other |
      | {"t": "nnull"}                                                | 0             | match   | other |
      | {"t": "istype", "v": "array", "vt": "array"}                  | [1]           | match   | other |
      | {"t": "istype", "v": "number", "vt": "number"}                | "1"           | other   | match |
      | {"t": "istype", "v": "json", "vt": "json"}                    | "{\"a\": 1}"  | match   | other |
      | {"t": "empty"}                                                | ""            | match   | other |
      | {"t": "nempty"}                                               | []            | other   | match |
      | {"t": "hask", "v": "k", "vt": "str"}                          | {"k": 1}      | match   | other |
      | {"t": "eq", "v": "1", "vt": "num"}                            | "1"           | match   | other |

  Scenario Outline: Change rules set, change and move typed values
    # host in 'in' -> change (<rule>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [<rule>], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<path>" is <value>

    Examples:
      | msg                                    | rule                                                                                           | path    | value      |
      | {"payload": "orig"}                    | {"t": "set", "p": "payload", "pt": "msg", "to": "5", "tot": "num"}                             | payload | 5          |
      | {"payload": "orig"}                    | {"t": "set", "p": "payload", "pt": "msg", "to": "true", "tot": "bool"}                         | payload | true       |
      | {"payload": {}}                        | {"t": "set", "p": "payload.a", "pt": "msg", "to": "{\"b\": [1]}", "tot": "json"}               | payload | {"a": {"b": [1]}} |
      | {"payload": "orig", "x": {"y": "v"}}   | {"t": "set", "p": "copy", "pt": "msg", "to": "x", "tot": "msg", "dc": true}                    | copy.y  | "v"        |
      | {"payload": "orig"}                    | {"t": "change", "p": "payload", "pt": "msg", "from": "o", "fromt": "str", "to": "0", "tot": "str"} | payload | "0rig" |
      | {"payload": "orig"}                    | {"t": "change", "p": "payload", "pt": "msg", "from": "(r)(i)", "fromt": "re", "to": "$2$1", "tot": "str"} | payload | "oirg" |
      | {"payload": 5}                         | {"t": "change", "p": "payload", "pt": "msg", "from": "5", "fromt": "num", "to": "five", "tot": "str"} | payload | "five" |
      | {"payload": "orig", "x": {"y": "v"}}   | {"t": "move", "p": "x.y", "pt": "msg", "to": "topic", "tot": "msg"}                            | topic   | "v"        |

  Scenario Outline: Range scales, clamps, rolls and rounds
    # host in 'in' -> range (0..10 -> 0..100, <action>, round <round>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["r"]]},
        {"id": "r", "type": "range", "minin": "0", "maxin": "10", "minout": "0", "maxout": "100",
         "action": "<action>", "round": <round>, "property": "payload", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload <in> on channel "in"
    Then channel "out" receives a message with payload <out>

    Examples:
      | action | round | in    | out  |
      | scale  | false | 5     | 50   |
      | scale  | false | 15    | 150  |
      | clamp  | false | 15    | 100  |
      | clamp  | false | -1    | 0    |
      | roll   | false | 15    | 50   |
      | scale  | true  | 3.33  | 33   |
      | scale  | false | "2.5" | 25   |

  Scenario: Range drops values outside the input range
    # host in 'in' -> range (0..10 -> 0..100, drop) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["r"]]},
        {"id": "r", "type": "range", "minin": "0", "maxin": "10", "minout": "0", "maxout": "100",
         "action": "drop", "round": false, "property": "payload", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads 15, 5 on channel "in"
    Then channel "out" receives payloads 50

  Scenario Outline: Trigger sends a first and a second message
    # host in 'in' -> trigger (<op1> then <op2> after 1 s, <outputs> output(s)) -> host out 'out' / 'second'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["t"]]},
        {"id": "t", "type": "trigger", "op1": "<op1>", "op1type": "<op1type>", "op2": "<op2>", "op2type": "<op2type>",
         "duration": "1", "extend": false, "overrideDelay": false, "units": "s", "reset": "", "bytopic": "all",
         "topic": "topic", "outputs": <outputs>, "wires": [["out"], ["second"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "second", "type": "host out", "channel": "second", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "go" on channel "in"
    Then channel "out" receives payloads <first>
    And channel "second" <second>

    Examples:
      | op1   | op1type | op2 | op2type | outputs | first          | second                   |
      | start | str     | end | str     | 1       | "start", "end" | receives nothing         |
      | start | str     | end | str     | 2       | "start"        | receives payloads "end"  |
      |       | pay     | 7   | num     | 1       | "go", 7        | receives nothing         |
      |       | pay     |     | payl    | 1       | "go", "go"     | receives nothing         |

  Scenario: Trigger is reset by a reset payload
    # host in 'in' -> trigger ('start' then 'end' after 1 s, reset payload 'stop') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["t"]]},
        {"id": "t", "type": "trigger", "op1": "start", "op1type": "str", "op2": "end", "op2type": "str",
         "duration": "1", "extend": false, "overrideDelay": false, "units": "s", "reset": "stop", "bytopic": "all",
         "topic": "topic", "outputs": 1, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads "go", "stop" on channel "in"
    Then channel "out" receives payloads "start"

  Scenario Outline: Delay queues, overrides, flushes and resets
    # host in 'in' -> delay (<pause>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["d"]]},
        {"id": "d", "type": "delay", "pauseType": "<pause>", "timeout": "<timeout>", "timeoutUnits": "seconds", "rate": "1",
         "nbRateUnits": "1", "rateUnits": "second", "drop": false, "allowrate": false, "outputs": 1,
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <messages> on channel "in"
    Then channel "out" <received>

    Examples:
      | pause  | timeout | messages                                                                                       | received                  |
      | rate   | 5       | {"payload": 1} and {"payload": 2} and {"payload": 3}                                           | receives payloads 1, 2, 3 |
      | queue  | 5       | {"payload": 1, "topic": "a"} and {"payload": 2, "topic": "a"} and {"payload": 3, "topic": "b"} | receives payloads 2, 3    |
      | delayv | 5       | {"payload": 1, "delay": 100} and {"payload": 2, "delay": 50}                                   | receives payloads 2, 1    |
      | delay  | 1       | {"payload": 1} and {"payload": 2}                                                              | receives payloads 1, 2    |
      | delay  | 1       | {"payload": 1} and {"payload": 2} and {"reset": true}                                          | receives nothing          |
      | delay  | 5       | {"payload": 1} and {"payload": 2} and {"flush": true}                                          | receives payloads 1, 2    |

  Scenario Outline: Template output formats
    # host in 'in' -> template (<template>, output <output>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["tp"]]},
        {"id": "tp", "type": "template", "field": "payload", "fieldType": "msg", "format": "handlebars",
         "syntax": "<syntax>", "template": "<template>", "output": "<output>", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload {"n": 2, "s": "x"} on channel "in"
    Then channel "out" receives a message with payload <result>

    Examples:
      | syntax   | template                              | output | result                  |
      | mustache | n={{payload.n}} s={{payload.s}}       | str    | "n=2 s=x"               |
      | mustache | {\"v\": {{payload.n}}, \"l\": [1, 2]} | json   | {"v": 2, "l": [1, 2]}   |
      | mustache | v: {{payload.n}}                      | yaml   | {"v": 2}                |
      | plain    | {{payload.n}} stays                   | str    | "{{payload.n}} stays"   |
      | mustache | {{#payload.s}}set{{/payload.s}}{{^payload.z}} no z{{/payload.z}} | str | "set no z" |

  Scenario Outline: Filter bands block small changes
    # host in 'in' -> filter (<func>, gap <gap>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "rbe", "func": "<func>", "gap": "<gap>", "start": "", "inout": "out", "septopics": true,
         "property": "payload", "topi": "topic", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads <in> on channel "in"
    Then channel "out" receives payloads <out>

    Examples:
      | func         | gap | in               | out        |
      | deadband     | 10  | 0, 5, 11, 15, 22 | 0, 11, 22  |
      | deadbandEq   | 10  | 0, 10, 15, 20    | 0, 10, 20  |
      | narrowband   | 10  | 0, 5, 20, 3      | 0, 5, 3    |
      | deadband     | 10% | 100, 105, 111    | 100, 111   |
      | rbei         |     | 1, 1, 2          | 2          |

  Scenario Outline: Regular expressions in change rules behave like JavaScript
    # host in 'in' -> change (replace regex <regex> with <replacement> in payload) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [{"t": "change", "p": "payload", "pt": "msg", "from": "<regex>",
         "fromt": "re", "to": "<replacement>", "tot": "str"}], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload <in> on channel "in"
    Then channel "out" receives a message with payload <out>

    Examples:
      | regex                           | replacement | in            | out           |
      | ([0-9]+)-([0-9]+)               | $2-$1       | "10-20"       | "20-10"       |
      | (?<y>[0-9]{4})-(?<m>[0-9]{2})   | $<m>/$<y>   | "2024-06"     | "06/2024"     |
      | o                               | [$&]        | "foo"         | "f[o][o]"     |
      | b                               | <$`\|$'>   | "abc"         | "a<a\|c>c"   |
      | (a)\\\\1                        | X           | "aab"         | "Xb"          |
      | \\\\bw                          | W           | "hello world" | "hello World" |
      | (?=c)                           | ^           | "abc"         | "ab^c"        |
      | [^ ]+$                          | !           | "a b"         | "a !"         |
      | x*                              | -           | "ab"          | "-a-b-"       |
      | ä                               | ae          | "bär"         | "baer"        |

  Scenario Outline: Numbers are rendered like JavaScript
    # host in 'in' -> template ('{{payload}}') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["tp"]]},
        {"id": "tp", "type": "template", "field": "payload", "fieldType": "msg", "format": "handlebars",
         "syntax": "mustache", "template": "{{payload}}", "output": "str", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload <number> on channel "in"
    Then channel "out" receives a message with payload "<text>"

    Examples:
      | number                  | text                   |
      | 0.30000000000000004     | 0.30000000000000004    |
      | 1e21                    | 1e+21                  |
      | 0.0000001               | 1e-7                   |
      | 123456789012345680000   | 123456789012345680000  |
      | -0                      | 0                      |
      | 0.3333333333333333      | 0.3333333333333333     |
      | 5e-324                  | 5e-324                 |
      | 9007199254740992        | 9007199254740992       |
      | 100                     | 100                    |
