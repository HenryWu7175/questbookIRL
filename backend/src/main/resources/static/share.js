// The capability stays out of the request URL. Render user content as plain text.
async function openPage() {
    const status = document.querySelector('#status');
    const token = location.hash.slice(1);
    try {
        if (!/^[\w-]{43}$/.test(token)) throw new Error();
        const response = await fetch('/api/v1/shared', {
            method: 'POST', headers: {'X-Page-Link': token}, cache: 'no-store', credentials: 'omit'
        });
        if (!response.ok) throw new Error();
        const {page} = await response.json();
        document.querySelector('h1').textContent = page.name;
        status.textContent = page.quests.length + ' quests · To use your signed-in permissions, paste this URL into Account → Cloud pages → Open link in QuestBook.';
        const section = document.querySelector('section');
        for (const quest of page.quests) {
            const card = document.createElement('details');
            function append(tag, text) {
                const node = document.createElement(tag);
                node.textContent = text;
                card.append(node);
            }
            append('summary', quest.name);
            if (quest.description) append('p', quest.description);
            for (const task of quest.tasks) append('div', (task.completed ? '✓ ' : '○ ') + task.name);
            for (const reward of quest.rewards) append('div', reward.name + ' · ' + reward.xp + ' XP');
            section.append(card);
        }
    } catch {
        status.textContent = 'Unable to open this page. Check your connection or ask the owner for a new link.';
    }
}
window.addEventListener('hashchange', () => location.reload());
openPage();
