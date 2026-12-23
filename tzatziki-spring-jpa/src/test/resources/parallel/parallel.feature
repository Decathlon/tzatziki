Feature: to execute scenarios in parallel on the same application, even when they use the same ids and the same mocked urls

  Scenario Outline: the database, the mocks, the caches and the ids are isolated (<buyer>)
    Given that the users table will contain only:
      | firstName | lastName |
      | <buyer>   | Doe      |
    And that calling "http://pricing/prices/ball" will return a status OK_200 and:
      """
      <price>
      """

    # synchronous
    When we call "/users/1"
    Then we receive a status OK_200 and:
      """yml
      id: 1
      firstName: <buyer>
      """

    # cached
    When we call "/prices/ball"
    And we call "/prices/ball"
    Then we receive a status OK_200 and:
      """
      <price>
      """
    And "http://pricing/prices/ball" has received exactly 1 GET

    # asynchronous, with more ids than what Hibernate reserves at once
    When we post on "/users/1/orders?item=ball&quantity=60" a Map:
      """
      {}
      """
    Then we receive a status ACCEPTED_202
    And only 60 orders of "<buyer>" at <price> are saved

    Examples:
      | buyer    | price |
      | buyer1   | 1001 |
      | buyer2   | 1002 |
      | buyer3   | 1003 |
      | buyer4   | 1004 |
      | buyer5   | 1005 |
      | buyer6   | 1006 |
      | buyer7   | 1007 |
      | buyer8   | 1008 |
      | buyer9   | 1009 |
      | buyer10  | 1010 |
      | buyer11  | 1011 |
      | buyer12  | 1012 |
      | buyer13  | 1013 |
      | buyer14  | 1014 |
      | buyer15  | 1015 |
      | buyer16  | 1016 |
      | buyer17  | 1017 |
      | buyer18  | 1018 |
      | buyer19  | 1019 |
      | buyer20  | 1020 |
      | buyer21  | 1021 |
      | buyer22  | 1022 |
      | buyer23  | 1023 |
      | buyer24  | 1024 |
      | buyer25  | 1025 |
      | buyer26  | 1026 |
      | buyer27  | 1027 |
      | buyer28  | 1028 |
      | buyer29  | 1029 |
      | buyer30  | 1030 |
      | buyer31  | 1031 |
      | buyer32  | 1032 |
      | buyer33  | 1033 |
      | buyer34  | 1034 |
      | buyer35  | 1035 |
      | buyer36  | 1036 |
      | buyer37  | 1037 |
      | buyer38  | 1038 |
      | buyer39  | 1039 |
      | buyer40  | 1040 |

  Scenario: a datasource that routes to several pools is isolated as well
    Given that the users table will contain only:
      | firstName | lastName |
      | routed    | Doe      |
    Then a datasource routing to another pool of the same database finds "routed" in the users table

  Scenario: a call that can't be attributed to a scenario fails instead of reaching the wrong one
    Given that calling "http://pricing/prices/ball" will return a status OK_200
    And the users table contains nothing
    Then a thread that belongs to no scenario can access neither the database nor "http://pricing/prices/ball"

  @isolated
  Scenario: a scenario that can't be isolated is executed alone
    Then no other scenario is running

  @isolated
  Scenario: every thread belongs to the scenario that is executed alone
    Given that calling "http://pricing/prices/ball" will return a status OK_200 and:
      """
      isolated
      """
    And that the users table will contain only:
      | firstName | lastName |
      | isolated  | Doe      |
    Then a thread that belongs to no scenario can access the database and gets "isolated" from "http://pricing/prices/ball"
