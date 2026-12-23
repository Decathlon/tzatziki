Feature: scenarios calling the same MCP server at the same time

  Scenario Outline: a tool gets the mocks of its own scenario (<temperature>)
    Given that calling "/weather/v1/forecast?latitude=(.*)&longitude=(.*)&current=temperature_2m" will return:
      """json
      {"current": {"time": "2025-07-08T09:00", "interval": 900, "temperature_2m": <temperature>}}
      """
    When we call the MCP tool "getTemperature":
      """yml
      latitude: 10
      longitude: 20
      """
    Then we receive from MCP:
      """yml
      current:
        temperature_2m: <temperature>
      """

    Examples:
      | temperature |
      | 1.5 |
      | 2.5 |
      | 3.5 |
      | 4.5 |
      | 5.5 |
      | 6.5 |
      | 7.5 |
      | 8.5 |
