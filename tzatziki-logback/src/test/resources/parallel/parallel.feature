Feature: scenarios logging at the same time with their own levels

  Scenario Outline: the scenario <id> only sees its own logs, at the level <level>
    Given a com.decathlon logger set to <level>
    When we log as ERROR:
      """
      error of <id>
      """
    And we log as DEBUG:
      """
      debug of <id>
      """
    Then after 50ms the logs contain at least <errors> lines == "?e .*error of <id>"
    And the logs contain exactly <debugs> lines == "?e .*debug of <id>"
    And the logs contain exactly <total> lines == "?e .* of .*"

    Examples:
      | id  | level | errors | debugs | total |
      | 1-  | ERROR | 1      | 0      | 1     |
      | 2-  | DEBUG | 1      | 1      | 2     |
      | 3-  | OFF   | 0      | 0      | 0     |
      | 4-  | DEBUG | 1      | 1      | 2     |
      | 5-  | ERROR | 1      | 0      | 1     |
      | 6-  | DEBUG | 1      | 1      | 2     |
      | 7-  | OFF   | 0      | 0      | 0     |
      | 8-  | DEBUG | 1      | 1      | 2     |
      | 9-  | ERROR | 1      | 0      | 1     |
      | 10- | DEBUG | 1      | 1      | 2     |
      | 11- | OFF   | 0      | 0      | 0     |
      | 12- | DEBUG | 1      | 1      | 2     |
