Feature: scenarios using the same topics at the same time

  Scenario Outline: the messages of <name> are only received by this scenario
    Given that these json messages are consumed from the json-users-input topic:
      """yml
      - id: 1
        name: <name>
      - id: 2
        name: <name>
      """
    And that this json message is published on the exposed-users topic:
      """yml
      id: 1
      name: <name>
      """
    Then the json-users-input topic contains only these json messages:
      """yml
      - id: 1
        name: <name>
      - id: 2
        name: <name>
      """
    And the exposed-users topic contains only this json message:
      """yml
      id: 1
      name: <name>
      """
    And we have received 2 messages on the topic json-users-input
    And the messages have been received in the lane of this scenario
    And the address of a broker that is already the one of the lane is left untouched

    Examples:
      | name    |
      | bob     |
      | patrick |
      | carlo   |
      | sandy   |
      | eugene  |
      | sheldon |
      | pearl   |
      | gary    |
      | karen   |
      | squid   |
      | larry   |
      | puff    |

  Scenario: a thread that belongs to no scenario can't send a message
    Given that this json message is published on the json-users-input-2 topic:
      """yml
      id: 1
      name: bob
      """
    Then a thread that belongs to no scenario can't send a message on the json-users-input-2 topic

  Scenario Outline: the messages that <name> left on a topic are ignored by the next scenarios
    Given the leftovers topic contains 0 json messages
    When this json message is published on the leftovers topic:
      """yml
      id: 1
      name: <name>
      """

    Examples:
      | name    |
      | bob     |
      | patrick |
      | carlo   |
      | sandy   |
      | eugene  |
      | sheldon |
      | pearl   |
      | gary    |
      | karen   |

  Scenario Outline: the messages that <name> left unread on a topic already checked are ignored by the next scenarios
    Given this json message is published on the unread topic:
      """yml
      id: 1
      name: <name>
      """
    Then the unread topic contains only this json message:
      """yml
      id: 1
      name: <name>
      """
    And <name> leaves more unread messages on the unread topic than a single poll can return

    Examples:
      | name    |
      | bob     |
      | patrick |
      | carlo   |
      | sandy   |
      | eugene  |
      | sheldon |
      | pearl   |
      | gary    |
      | karen   |
