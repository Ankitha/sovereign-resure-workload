Set-StrictMode -Version Latest

function Assert-OrderShape {
    param(
        [AllowNull()]
        [object]$Order,
        [string]$Source = 'API',
        [int]$Index = 0
    )

    if ($null -eq $Order) {
        throw "Malformed $Source order at index $Index`: item is null."
    }
    $propertyNames = @($Order.PSObject.Properties.Name)
    $missing = @(@('customer', 'item', 'quantity') | Where-Object {
        $propertyNames -cnotcontains $_
    })
    if ($missing.Count -gt 0) {
        throw "Malformed $Source order at index $Index`: missing " +
            "required properties $($missing -join ', ')."
    }

    $quantity = 0
    if ([string]::IsNullOrWhiteSpace([string]$Order.customer) -or
        [string]::IsNullOrWhiteSpace([string]$Order.item) -or
        -not [int]::TryParse([string]$Order.quantity, [ref]$quantity) -or
        $quantity -le 0) {
        throw "Malformed $Source order at index $Index`: customer and item must be " +
            'non-empty and quantity must be a positive integer.'
    }
}

function ConvertTo-ValidatedOrderList {
    param(
        [AllowNull()]
        [object[]]$Response
    )

    if ($null -eq $Response -or $Response.Count -eq 0) {
        return
    }

    for ($index = 0; $index -lt $Response.Count; $index++) {
        Assert-OrderShape -Order $Response[$index] -Source 'API' -Index $index
        Write-Output $Response[$index]
    }
}

function Test-OrderSeedExists {
    param(
        [object[]]$Orders,
        [Parameter(Mandatory)]
        [object]$Seed
    )

    Assert-OrderShape -Order $Seed -Source 'seed'
    foreach ($order in $Orders) {
        Assert-OrderShape -Order $order -Source 'API'
        if ($order.customer -ceq $Seed.customer -and
            $order.item -ceq $Seed.item -and
            [int]$order.quantity -eq [int]$Seed.quantity) {
            return $true
        }
    }
    return $false
}
