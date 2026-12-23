Feature: scenarios using the same topic at the same time

  Scenario Outline: the messages of <name> are only seen by this scenario
    Given that this json message is published on the shared-topic topic:
      """yml
      id: 1
      name: <name>
      """
    Then the shared-topic topic contains only this json message:
      """yml
      id: 1
      name: <name>
      """
    And the shared-topic topic contains 1 json message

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
