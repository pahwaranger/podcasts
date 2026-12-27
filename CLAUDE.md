# Working on this repository

- When a pull request changes how the app looks, show screenshots of the changed screens in its description. Put before
  and after side by side for every screen that was modified, and show new screens on their own. Nobody should have to
  open the files one by one.
  - The pictures are in `app/src/test/screenshots`. "Before" is the same file on the base branch. Add new screens to the
    `README.md` there.
  - If embedded pictures don't survive being posted, link to one page that shows every before and after instead.
- Open pull requests as drafts, and mark them ready only when the work is finished. The emulator tests start at that point,
  and they use most of the monthly GitHub Actions minutes. Don't merge until they have passed.
