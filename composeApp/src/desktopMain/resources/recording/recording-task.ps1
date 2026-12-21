# Copyright (C) 2026 ghbarker
# Originally developed for Nuvio + IPTV
# https://github.com/ghbarker/NuvioPlusIPTV-Desktop
# SPDX-License-Identifier: GPL-3.0-only
#
# Run as the current user. No password, elevated privileges or media details.
$ErrorActionPreference = 'Stop'
try {
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $scope = $env:NUVIO_DVR_SCOPE
    if ($scope -notmatch '^[0-9a-f-]{36}$') { exit 2 }
    $name = 'Nuvio Plus IPTV - Recording ' + $scope
    $source = 'Nuvio Plus IPTV DVR ' + $sid
    $service = New-Object -ComObject Schedule.Service
    $service.Connect()
    $folder = $service.GetFolder('\')
    $prior = $null
    try { $prior = $folder.GetTask($name) }
    catch { if ($_.Exception.HResult -ne -2147024894) { throw } }
    if ($prior -and $prior.Definition.RegistrationInfo.Source -ne $source) { exit 3 }
    if ($env:NUVIO_DVR_MODE -eq 'remove') {
        if ($prior) { $folder.DeleteTask($name, 0) }
        exit 0
    }
    $exe = $env:NUVIO_DVR_APP
    $arg = $env:NUVIO_DVR_WAKE
    if ($env:NUVIO_DVR_MODE -ne 'set' -or $arg -notmatch '^--recording-wake=[0-9a-f-]{36}$' -or
        [IO.Path]::GetFileName($exe) -ne 'Nuvio Plus IPTV.exe' -or ![IO.File]::Exists($exe)) { exit 4 }
    $at = [DateTimeOffset]::FromUnixTimeSeconds([long]$env:NUVIO_DVR_UTC).UtcDateTime
    $job = $service.NewTask(0)
    $job.RegistrationInfo.Source = $source
    $job.RegistrationInfo.Description = 'Start the next Nuvio recording when the app is closed. Cancel it in Nuvio to remove this task.'
    $job.Principal.UserId = $sid
    $job.Principal.LogonType = 3
    $job.Principal.RunLevel = 0
    $job.Settings.StartWhenAvailable = $true
    $job.Settings.WakeToRun = $true
    $job.Settings.DisallowStartIfOnBatteries = $false
    $job.Settings.StopIfGoingOnBatteries = $false
    $job.Settings.ExecutionTimeLimit = 'PT0S'
    $job.Settings.DeleteExpiredTaskAfter = 'PT1H'
    $job.Settings.MultipleInstances = 0
    $trigger = $job.Triggers.Create(1)
    $trigger.StartBoundary = $at.ToString('yyyy-MM-ddTHH:mm:ssZ')
    $trigger.EndBoundary = $at.AddDays(1).ToString('yyyy-MM-ddTHH:mm:ssZ')
    $action = $job.Actions.Create(0)
    $action.Path = $exe
    $action.Arguments = $arg
    $registered = $folder.RegisterTaskDefinition($name, $job, 6, $sid, $null, 3)
    if (!$registered.Enabled -or $registered.Definition.Actions.Item(1).Path -ne $exe -or
        $registered.Definition.Actions.Item(1).Arguments -ne $arg) { exit 5 }
    exit 0
} catch { exit 1 }
