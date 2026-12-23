Feature: scenarios using the same indexes at the same time

  Scenario Outline: the users index only has the documents of the scenario (<name>)
    Given that the users index is:
      """json
      {"mappings": {"properties": {"firstName": {"type": "keyword"}}}}
      """
    And that the users index will contain:
      | _id | firstName |
      | 1   | <name>    |
    Then during 300ms the users index contains only:
      | _id | firstName |
      | 1   | <name>    |

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario Outline: what the application creates before the first OpenSearch step is not deleted by another scenario (<name>)
    Given that the application creates the orders index
    Then after 200ms the orders index mapping is:
      """json
      {}
      """

    Examples:
      | name |
      | Darth |
      | Luke |
      | Leia |
      | Han |
      | Rey |
      | Finn |

  Scenario: a scenario without any OpenSearch step doesn't wait for those that have some, although their hooks are executed for it
    Then the scenario doesn't hold the shared resources
