// Recheck an old shelf when another tab signs out or changes accounts.
const scope = document.body.dataset.worldAccount;
if (scope !== undefined && 'BroadcastChannel' in window) {
  const channel = new BroadcastChannel('world-account');
  channel.postMessage(scope);
  if (document.querySelector('#private-shelf')) {
    channel.onmessage = event => {
      if (event.data !== scope) {
        document.querySelector('#main').replaceChildren();
        location.replace('/collection');
      }
    };
  }
}
