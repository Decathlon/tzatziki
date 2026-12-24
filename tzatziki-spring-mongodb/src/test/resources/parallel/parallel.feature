Feature: scenarios using the same collections at the same time

  Scenario Outline: the documents of <name> are only seen by this scenario
    Given that the users document will contain only:
      | id | firstName |
      | 1  | <name>    |
    When we call "/users/1"
    Then we receive:
      """yml
      id: 1
      firstName: <name>
      """
    And during 200ms the users document contains only:
      | id | firstName |
      | 1  | <name>    |

    Examples:
      | name  |
      | Darth |
      | Luke  |
      | Leia  |
      | Han   |
      | Rey   |
      | Finn  |
      | Poe   |
      | Kylo  |

  Scenario: the transactions are done in the database of the lane
    Given that the users document will contain only:
      | id | firstName |
      | 1  | Obi-Wan   |
    When the user "Anakin" is saved in a transaction that is rolled back
    Then the users document contains only:
      | id | firstName |
      | 1  | Obi-Wan   |

  Scenario: what the application creates while starting is available in each lane
    Then the lanes start with the documents and the indexes created by the application

  Scenario: a thread that belongs to no scenario is rejected
    Then a thread that belongs to no scenario can't access the mongo database
