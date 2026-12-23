on run
	set appPosix to POSIX path of (path to me)
	set scriptPath to (do shell script "dirname " & quoted form of appPosix) & "/推送剪贴板到枝墨.sh"
	try
		do shell script quoted form of scriptPath
	on error errMsg
		display notification errMsg with title "枝墨笔记推送失败"
	end try
end run

on open droppedItems
	set appPosix to POSIX path of (path to me)
	set scriptPath to (do shell script "dirname " & quoted form of appPosix) & "/推送剪贴板到枝墨.sh"
	set args to ""
	repeat with f in droppedItems
		set args to args & " " & quoted form of (POSIX path of f)
	end repeat
	try
		do shell script quoted form of scriptPath & args
	on error errMsg
		display notification errMsg with title "枝墨笔记推送失败"
	end try
end open

